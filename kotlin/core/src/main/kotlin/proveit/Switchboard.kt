package proveit

import kotlinx.serialization.Serializable

/**
 * What one device tells another so that they can connect. It travels through the
 * server as text. `sdp` and the candidates come from WebRTC and mean nothing here.
 */
@Serializable
data class CallNote(
    /** One attempt at connecting. The answer carries the id of the offer. */
    val id: String,
    /** Whose `call` this is meant for, so that an old note is not taken for a new one. */
    val call: String,
    val offer: Boolean, val sdp: String,
    /** Ways to reach the device. More are added at the end as they are found. */
    val candidates: List<Candidate> = emptyList(),
) {
    @Serializable data class Candidate(val sdp: String, val mid: String? = null, val line: Int)

    val text get() = json.encodeToString(serializer(), this)
    companion object { fun read(text: String) = runCatching { json.decodeFromString(serializer(), text) }.getOrNull() }
}

/**
 * Decides who calls whom, the same way as Switchboard.swift: change both. It gets
 * what the server says every few seconds and returns what to do. Every answer is
 * complete, so a lost one does no harm.
 */
class Switchboard(private val me: String, private val call: String) {
    /** [call] changes when they turn voice off and on again. */
    data class Peer(val id: String, val call: String, val note: CallNote?)

    sealed interface Step {
        val peer: String
        data class HangUp(override val peer: String) : Step
        /** Make an offer with this id, for the other's call. */
        data class Offer(override val peer: String, val id: String, val call: String) : Step
        data class Answer(override val peer: String, val offer: CallNote) : Step
        data class Accept(override val peer: String, val answer: CallNote) : Step
        data class Add(override val peer: String, val candidates: List<CallNote.Candidate>) : Step
    }

    /** [taken]: how many of their candidates we have. [since]: the last change. */
    private class Line(val id: String, val call: String, var accepted: Boolean, var since: Long, var taken: Int = 0, var connected: Boolean = false)
    private val lines = mutableMapOf<String, Line>()

    val connected get() = lines.filterValues { it.connected }.keys.toSet()
    /** Somebody is there but cannot be heard yet. */
    fun isConnecting(peers: List<Peer>) = peers.any { lines[it.id]?.connected != true }

    fun take(peers: List<Peer>, now: Long): List<Step> {
        val steps = mutableListOf<Step>()
        fun drop(id: String) { if (lines.remove(id) != null) steps += Step.HangUp(id) }
        for ((id, line) in lines.toMap()) if (peers.none { it.id == id && it.call == line.call }) drop(id)
        for (peer in peers) {
            val note = peer.note
            if (me < peer.id) { // ours to offer
                lines[peer.id]?.let { if (!it.connected && now - it.since >= PATIENCE) drop(peer.id) }
                val line = lines[peer.id]
                if (line == null) {
                    val id = newID()
                    lines[peer.id] = Line(id, peer.call, false, now)
                    steps += Step.Offer(peer.id, id, peer.call)
                    continue
                }
                if (note == null || note.offer || note.id != line.id) continue
                if (!line.accepted) { line.accepted = true; steps += Step.Accept(peer.id, note) }
            } else {
                if (note == null || !note.offer || note.call != call) continue
                if (lines[peer.id]?.id != note.id) {
                    drop(peer.id)
                    lines[peer.id] = Line(note.id, peer.call, true, now)
                    steps += Step.Answer(peer.id, note)
                }
            }
            val line = lines.getValue(peer.id)
            if (note.candidates.size > line.taken) {
                steps += Step.Add(peer.id, note.candidates.drop(line.taken))
                line.taken = note.candidates.size
            }
        }
        return steps
    }

    /** What WebRTC says about an attempt. [gaveUp]: do not wait before the next one. */
    fun changed(peer: String, id: String, connected: Boolean, now: Long, gaveUp: Boolean = false) {
        val line = lines[peer]?.takeIf { it.id == id } ?: return
        if (line.connected != connected) line.since = now
        line.connected = connected
        if (gaveUp) line.since = now - PATIENCE
    }

    /** Milliseconds. Long enough for a slow network, and to come back from a short gap. */
    companion object { const val PATIENCE = 20_000L }
}
