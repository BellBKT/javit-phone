package com.javit.companion

import com.javit.companion.core.satellite.SatelliteTalkerArbitrator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SatelliteTalkerArbitratorTest {

    @Test
    fun simultaneousSameWakeWordLocksFirstBoardAndSuppressesSecond() {
        val arb = SatelliteTalkerArbitrator()
        val boardA = "192.168.1.123"
        val boardB = "192.168.1.124"

        // t=0ms: Board A wakes first
        assertEquals(SatelliteTalkerArbitrator.StartDecision.ACCEPT, arb.onCtrlStart(boardA, 1_000L))
        assertEquals(boardA, arb.activeTalkerIp)

        // t=60ms: Board B wakes from the same "Hi ESP" -> must be rejected
        assertEquals(SatelliteTalkerArbitrator.StartDecision.REJECT_COLLISION, arb.onCtrlStart(boardB, 1_060L))
        assertEquals(boardA, arb.activeTalkerIp)

        // t=100ms..2800ms: Both stream mic packets -> only Board A is accepted
        assertTrue(arb.onMicPacket(boardA, 1_100L))
        assertFalse(arb.onMicPacket(boardB, 1_105L))
        assertTrue(arb.onMicPacket(boardA, 2_500L))
        assertFalse(arb.onMicPacket(boardB, 2_510L))

        // t=4200ms: Board A finishes speaking -> CTRL_STOP accepted
        assertTrue(arb.onCtrlStop(boardA, 4_200L))
        assertFalse(arb.peerMicStreaming)
        assertEquals(boardA, arb.activeTalkerIp)

        // t=4250ms: Board B still sends tail mic & late CTRL_STOP -> must NOT steal activeTalkerIp!
        assertFalse(arb.onMicPacket(boardB, 4_250L))
        assertEquals(boardA, arb.activeTalkerIp)
        assertFalse(arb.onCtrlStop(boardB, 4_400L))
        assertEquals(boardA, arb.activeTalkerIp)

        // t=9000ms: Next turn on Board B -> cleanly accepted!
        assertEquals(SatelliteTalkerArbitrator.StartDecision.ACCEPT, arb.onCtrlStart(boardB, 9_000L))
        assertEquals(boardB, arb.activeTalkerIp)
        assertTrue(arb.onMicPacket(boardB, 9_040L))
        assertFalse(arb.onMicPacket(boardA, 9_050L))
    }

    @Test
    fun releasesLockIfWinningBoardDropsStopPacket() {
        val arb = SatelliteTalkerArbitrator()
        val boardA = "192.168.1.123"
        val boardB = "192.168.1.124"

        assertEquals(SatelliteTalkerArbitrator.StartDecision.ACCEPT, arb.onCtrlStart(boardA, 1_000L))
        assertTrue(arb.onMicPacket(boardA, 1_200L))

        // Still inside collision window & active mic -> B rejected
        assertEquals(SatelliteTalkerArbitrator.StartDecision.REJECT_COLLISION, arb.onCtrlStart(boardB, 2_500L))

        // Board A stops sending mic (e.g. lost CTRL_STOP) and 4s pass -> B can take over cleanly
        assertEquals(SatelliteTalkerArbitrator.StartDecision.ACCEPT, arb.onCtrlStart(boardB, 5_000L))
        assertEquals(boardB, arb.activeTalkerIp)
    }

    @Test
    fun debouncesDuplicateStartFromSameBoard() {
        val arb = SatelliteTalkerArbitrator()
        val boardA = "192.168.1.123"

        assertEquals(SatelliteTalkerArbitrator.StartDecision.ACCEPT, arb.onCtrlStart(boardA, 1_000L))
        assertEquals(SatelliteTalkerArbitrator.StartDecision.IGNORE_DEBOUNCE, arb.onCtrlStart(boardA, 1_100L))
    }
}
