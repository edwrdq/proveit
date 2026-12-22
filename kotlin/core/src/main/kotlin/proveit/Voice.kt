package proveit

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Addresses and a password for the relay, from the server. */
@Serializable data class Relay(val urls: List<String>, val username: String, val password: String)

/** Microphone, sound and WebRTC. Each system has its own. */
interface Sound {
    enum class Event { CONNECTED, LOST, FAILED }

    /** Opens the microphone. Throws a [ServerError] with a few words if it cannot. */
    fun start()
    fun mute(on: Boolean)
    /** Closes everything, also the lines that are still open. */
    fun stop()
    /** Somebody to talk to. [event] and [found] come from a thread of their own, and must not wait for anything. */
    fun open(relay: Relay?, found: (CallNote.Candidate) -> Unit, event: (Event) -> Unit): Line

    /** The connection to one other device. These wait for WebRTC. */
    interface Line {
        fun offer(): String?
        fun answer(sdp: String): String?
        fun accept(sdp: String): Boolean
        fun add(candidates: List<CallNote.Candidate>)
        fun close()
    }
}

/**
 * Voice chat in a room, from device to device. The server only passes on how to
 * connect. Nothing is recorded, and the video has no sound. Like Voice.swift.
 */
class Voice(private val account: Account, private val sound: Sound, private val now: () -> Long = System::currentTimeMillis, private val later: (() -> Unit) -> Unit) {
    @Volatile var isOn = false; private set
    @Volatile var isMuted = false; private set
    /** Who is connected, and so can really be heard. */
    @Volatile var hears: List<Person> = emptyList(); private set
    /** Why it did not work, in a few words. */
    @Volatile var problem: String? = null; private set
    var changed: () -> Unit = {}

    @Serializable private data class Talker(val id: String, val username: String, val call: String, val note: String? = null)
    @Serializable private data class Answer(val people: List<Talker>, val relay: Relay? = null)
    private class Call(val id: String, val line: Sound.Line) { var note: CallNote? = null; val found = mutableListOf<CallNote.Candidate>() }

    /**
     * One time that voice is on. Turning it off and on makes a new one, so nothing
     * late can end up in the wrong place. Its fields are guarded by `this`, which is
     * never held while waiting: WebRTC's threads need it too.
     */
    private inner class Round(val group: String, me: String) {
        val word = newID() // new each time, so the others notice
        val board = Switchboard(me, word)
        val calls = mutableMapOf<String, Call>()
        var people = emptyList<Person>()
        var relay: Relay? = null
        var sent = emptyMap<String, String>()
        var started = false

        val path get() = "/api/proveit/groups/$group/room/voice"
        val isCurrent get() = round === this

        fun ask(first: Boolean = false): Answer {
            val notes = synchronized(this) { calls.mapNotNull { (peer, c) -> c.note?.let { peer to it.copy(candidates = c.found.toList()).text } }.toMap() }
            val answer: Answer = account.ask {
                it.ask("POST", path, buildJsonObject {
                    put("call", word); put("muted", isMuted)
                    if (first) put("relay", true)
                    // The server keeps the old ones, so they travel only when something is new.
                    if (notes != sent) putJsonObject("notes") { for ((peer, note) in notes) put(peer, note) }
                })
            }
            sent = notes
            return answer
        }

        fun run() {
            try {
                relay = ask(first = true).relay
                synchronized(this@Voice) { if (!isCurrent) return; sound.start(); started = true; sound.mute(isMuted) }
            } catch (e: Exception) {
                // Before the microphone is let go: whoever hung up meanwhile has done it.
                if (end(this, tell = started || e !is ServerError || !e.isOffline)) { problem = (e as? ServerError)?.message ?: "did not work"; changed() }
                return
            }
            while (isCurrent) {
                var wait = 3000L
                try {
                    val answer = ask()
                    val peers = answer.people.map { Switchboard.Peer(it.id, it.call, it.note?.let(CallNote::read)) }
                    val steps = synchronized(this) { people = answer.people.map { Person(it.id, it.username) }; board.take(peers, now()) }
                    for (step in steps) { if (!isCurrent) return; perform(step) }
                    refresh()
                    // A new note should not wait.
                    wait = if (steps.isNotEmpty()) 200 else if (synchronized(this) { board.isConnecting(peers) }) 1000 else 3000
                } catch (e: ServerError) {
                    // The room is over, or we are out of the group. Without a connection, those who are connected still hear each other.
                    if (e.status == 404 || e.isSignedOut) { end(this, tell = false); return }
                }
                Thread.sleep(wait)
            }
        }

        private fun perform(step: Switchboard.Step) {
            when (step) {
                is Switchboard.Step.HangUp -> synchronized(this) { calls.remove(step.peer) }?.line?.close()
                is Switchboard.Step.Offer -> open(step.peer, step.id)?.let { c -> c.line.offer()?.let { write(c, CallNote(step.id, step.call, true, it)) } }
                is Switchboard.Step.Answer -> open(step.peer, step.offer.id)?.let { c -> c.line.answer(step.offer.sdp)?.let { write(c, CallNote(step.offer.id, "", false, it)) } }
                is Switchboard.Step.Accept -> {
                    val line = synchronized(this) { calls[step.peer] }?.line ?: return
                    if (!line.accept(step.answer.sdp)) synchronized(this) { board.changed(step.peer, step.answer.id, false, now(), gaveUp = true) }
                }
                is Switchboard.Step.Add -> synchronized(this) { calls[step.peer] }?.line?.add(step.candidates)
            }
        }

        private fun write(call: Call, note: CallNote) = synchronized(this) { call.note = note }

        private fun open(peer: String, id: String): Call? {
            // Not after the sound is stopped: that would open a line that nobody closes.
            synchronized(this@Voice) {
                if (!isCurrent) return null
                val early = mutableListOf<CallNote.Candidate>(); var call: Call? = null
                val line = sound.open(relay, { c -> synchronized(this) { (call?.found ?: early) += c } }) { event ->
                    synchronized(this) { board.changed(peer, id, event == Sound.Event.CONNECTED, now(), gaveUp = event == Sound.Event.FAILED) }
                    refresh()
                }
                return synchronized(this) { Call(id, line).also { it.found += early; call = it; calls[peer] = it } }
            }
        }

        private fun refresh() {
            val new = synchronized(this) { val on = board.connected; people.filter { it.id in on } }
            if (isCurrent && new != hears) { hears = new; changed() }
        }
    }

    @Volatile private var round: Round? = null

    fun toggle(group: String) {
        if (isOn) return hangUp()
        val me = account.id ?: return
        val new = synchronized(this) {
            if (round != null) return
            problem = null; isMuted = false; isOn = true
            Round(group, me).also { round = it }
        }
        changed()
        later { new.run() }
    }

    fun mute() {
        isMuted = !isMuted
        val muted = isMuted
        later { synchronized(this) { if (round?.started == true) sound.mute(muted) } } // the others get silence
        changed()
    }

    /** [tell] is false when the seat is given up anyway. */
    fun hangUp(tell: Boolean = true) {
        problem = null
        val old = round ?: return
        // The words change at once. Closing the sound can take a moment.
        isOn = false; hears = emptyList()
        changed()
        later { end(old, tell) }
    }

    /** False if somebody else ended it already. */
    private fun end(old: Round, tell: Boolean): Boolean {
        synchronized(this) {
            if (round !== old) return false
            round = null
            isOn = false; hears = emptyList()
            // Without these the microphone is off.
            if (old.started) sound.stop()
        }
        changed()
        if (tell) runCatching { account.ask { it.send("DELETE", old.path) } }
        return true
    }

    /** For pictures. */
    fun pretend(people: List<Person>) { isOn = true; hears = people }
}
