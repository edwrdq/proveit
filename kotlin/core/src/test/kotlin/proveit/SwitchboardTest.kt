package proveit

import kotlin.test.*
import proveit.Switchboard.Step

/** The same cases as SwitchboardTests.swift: devices, and a server that only passes notes on. */
class SwitchboardTest {
    private class Phone(id: String, val call: String) { val board = Switchboard(id, call); val notes = mutableMapOf<String, CallNote>(); val log = mutableListOf<Step>() }
    private val phones = sortedMapOf<String, Phone>()
    private var now = 0L
    private fun join(id: String, call: String) { phones[id] = Phone(id, call) }
    private fun phone(id: String) = phones.getValue(id)

    /** One request of one device. Returns what it did. */
    private fun ask(me: String): List<Step> {
        val peers = phones.filterKeys { it != me }.map { (id, p) -> Switchboard.Peer(id, p.call, p.notes[me]) }
        val steps = phone(me).board.take(peers, now)
        for (s in steps) when (s) {
            is Step.HangUp -> phone(me).notes.remove(s.peer)
            is Step.Offer -> phone(me).notes[s.peer] = CallNote(s.id, s.call, true, "offer")
            is Step.Answer -> phone(me).notes[s.peer] = CallNote(s.offer.id, "", false, "answer")
            else -> {}
        }
        phone(me).log += steps
        now += 1000
        return steps
    }
    private fun connect(on: Boolean = true, gaveUp: Boolean = false) {
        for ((x, y) in listOf("ann" to "ben", "ben" to "ann")) phone(x).notes[y]?.let { phone(x).board.changed(y, it.id, on, now, gaveUp) }
    }
    private fun pair() { phones.clear(); now = 0; join("ann", "1"); join("ben", "2") }

    @Test fun onlyOneOfTwoOffersAndEachStepHappensOnce() {
        pair()
        assertEquals(emptyList(), ask("ben"))
        val offer = ask("ann").single() as Step.Offer
        assertEquals("2", offer.call)
        assertEquals(emptyList(), ask("ann"))
        assertEquals(offer.id, (ask("ben").single() as Step.Answer).offer.id)
        assertEquals(listOf<Step>(Step.Accept("ben", phone("ben").notes["ann"]!!)), ask("ann"))
        assertTrue(ask("ann").isEmpty() && ask("ben").isEmpty())
        connect(); now += 1_000_000
        assertTrue(ask("ann").isEmpty() && phone("ann").board.connected == setOf("ben"))
    }

    @Test fun candidatesAreTakenOnceEach() {
        pair(); ask("ann")
        val one = CallNote.Candidate("one", "0", 0); val two = CallNote.Candidate("two", null, 0)
        fun set(vararg c: CallNote.Candidate) { phone("ann").notes["ben"] = phone("ann").notes["ben"]!!.copy(candidates = c.toList()) }
        set(one); assertEquals(Step.Add("ann", listOf(one)), ask("ben").last())
        set(one, two); assertEquals(listOf<Step>(Step.Add("ann", listOf(two))), ask("ben"))
        assertTrue(ask("ben").isEmpty())
    }

    @Test fun aDeadConnectionIsOfferedAgainAfterAWhile() {
        pair(); for (who in listOf("ann", "ben", "ann")) ask(who)
        connect(); now += 100_000; connect(false)
        assertTrue(ask("ann").isEmpty()) // it may come back by itself
        now += Switchboard.PATIENCE
        assertTrue(ask("ann").let { it.first() is Step.HangUp && it.last() is Step.Offer })
        assertTrue(ask("ben").let { it.first() is Step.HangUp && it.last() is Step.Answer })
        connect(false, gaveUp = true) // right away
        assertEquals(2, ask("ann").size)
    }

    @Test fun turningVoiceOffAndOnAgain() {
        for (back in listOf("ann", "ben")) { // the one who offers, and the one who answers
            pair(); for (who in listOf("ann", "ben", "ann")) ask(who)
            connect()
            join(back, "3") // the other never heard that they were gone, and an old note is still there
            repeat(2) { ask("ben"); ask("ann") }
            ask("ben"); ask("ann")
            val a = phone("ann").notes["ben"]!!; val b = phone("ben").notes["ann"]!!
            assertTrue(a.id == b.id && !b.offer)
            assertTrue(phone("ann").log.last() is Step.Accept, back)
        }
    }

    @Test fun leavingHangsUp() {
        pair(); ask("ann"); ask("ben")
        phones.remove("ann")
        assertEquals(listOf<Step>(Step.HangUp("ann")), ask("ben"))
        assertTrue(ask("ben").isEmpty())
    }

    @Test fun fourPeopleMakeSixConnections() {
        listOf("a", "b", "c", "d").forEachIndexed { i, who -> join(who, "$i") }
        repeat(3) { for (who in listOf("d", "b", "a", "c")) ask(who) }
        val all = phones.values.flatMap { it.log }
        assertEquals(listOf(6, 6, 0), listOf(all.count { it is Step.Offer }, all.count { it is Step.Accept }, all.count { it is Step.HangUp }))
    }

    @Test fun notesAreTheSameAsThePhonesNotes() {
        val note = CallNote("x", "c", true, "v=0\r\n\"quoted\"", listOf(CallNote.Candidate("candidate:1", "0", 0)))
        assertEquals(note, CallNote.read(note.text))
        assertNull(CallNote.read("nonsense"))
        // Swift leaves out what is missing and insists on `candidates`.
        assertEquals("""{"id":"x","call":"","offer":false,"sdp":"s","candidates":[]}""", CallNote("x", "", false, "s").text)
        assertEquals(CallNote.Candidate("c", null, 0), CallNote.read("""{"id":"x","call":"","offer":false,"sdp":"s","candidates":[{"sdp":"c","line":0}]}""")!!.candidates.single())
    }
}
