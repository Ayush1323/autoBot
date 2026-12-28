package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.automation.session.SessionState.*
import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StateMachineTest {
    @Test fun terminalAndEntryStates() {
        for (next in SessionState.entries) {
            assertEquals(next == STOPPED, STOPPED.canMoveTo(next))
            assertEquals(next in setOf(IDLE, INITIALIZING, STOPPED), IDLE.canMoveTo(next))
            assertEquals(next in setOf(PAUSED, WAITING, STOPPED), PAUSED.canMoveTo(next))
        }
    }

    @Test fun makingAMoveRequiresAnalysis() {
        for (from in SessionState.entries) {
            if (from != ANALYZING && from != MAKING_MOVE) assertFalse("$from", from.canMoveTo(MAKING_MOVE))
            if (from != BOARD_DETECTED && from != ANALYZING) assertFalse("$from", from.canMoveTo(ANALYZING))
        }
        assertTrue(ANALYZING.canMoveTo(MAKING_MOVE))
    }

    /**
     * Random screens, confidences, boards, rejections, pauses and restarts. An illegal transition makes
     * the controller stop with "Unexpected failure".
     */
    @Test fun randomizedSessionsKeepTheInvariants() = runTest {
        var totalSent = 0
        for (seed in 0 until 300) {
            val random = Random(seed)
            val h = Harness(this, SessionConfig(restartMatches = true, maxMatches = 4, maxRuntimeMillis = 600_000))
            h.adapter.restartAllowed = true
            var occupied = emptySet<com.mindinventory.autobot.core.models.Edge>()
            var held = myTurn()
            h.adapter.script = {
                if (random.nextInt(3) == 0) {
                    if (random.nextInt(4) == 0) occupied = occupied + GEOMETRY.edgeAt(random.nextInt(GEOMETRY.edgeCount))
                    if (random.nextInt(40) == 0) occupied = emptySet()
                    val screen = if (random.nextBoolean()) ScreenState.PLAYER_TURN
                    else ScreenState.entries.random(random)
                    held = obs(
                        screen,
                        if (random.nextInt(8) == 0) null else occupied,
                        confidence = if (random.nextInt(8) == 0) 0.5 else 1.0,
                        boardConfidence = if (random.nextInt(8) == 0) 0.5 else 1.0,
                        geometry = if (random.nextInt(60) == 0) BoardGeometry(3, 4) else GEOMETRY,
                    )
                }
                held
            }
            h.adapter.onExecute = { move ->
                when (random.nextInt(5)) {
                    0 -> ExecuteResult.Rejected("random")
                    1 -> ExecuteResult.Sent
                    else -> {
                        occupied = occupied + move
                        held = obs(ScreenState.OPPONENT_TURN, occupied)
                        ExecuteResult.Sent
                    }
                }
            }
            h.engine.during = { if (random.nextInt(8) == 0) h.pause() }
            h.start()
            repeat(200) {
                h.advance(random.nextLong(1, 1500))
                when (random.nextInt(12)) {
                    0 -> h.pause()
                    1, 2 -> h.resume()
                }
            }
            h.end()

            assertEquals("seed $seed", STOPPED, h.status.state)
            assertEquals("seed $seed", 1, h.log.finished)
            assertFalse("seed $seed: ${h.log.events}", h.log.stopReason!!.startsWith("Unexpected failure"))
            for (s in h.sent) {
                assertEquals("seed $seed", MAKING_MOVE, s.state)
                assertEquals("seed $seed", ScreenState.PLAYER_TURN, s.basis.screen.state)
                assertTrue("seed $seed", s.basis.screen.confidence >= 0.85)
                assertTrue("seed $seed", s.basis.board!!.confidence >= 0.85)
                assertFalse("seed $seed", s.move in s.basis.board!!.occupied)
                assertFalse("seed $seed sent while paused", s.pausedRequested)
            }
            totalSent += h.sent.size
        }
        assertTrue("fuzz exercised sending: $totalSent", totalSent > 100)
    }
}
