package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitsAndRecoveryTest {
    private fun TestScope.harness(config: SessionConfig = SessionConfig(), current: Observation = myTurn()) =
        Harness(this, config).apply { adapter.current = current }

    private fun Harness.assertStopped(reasonPart: String) {
        assertEquals(SessionState.STOPPED, status.state)
        assertTrue("reason ${log.stopReason}", log.stopReason!!.contains(reasonPart))
    }

    @Test fun maxRuntime() = runTest {
        val h = harness(SessionConfig(maxRuntimeMillis = 10_000), obs(ScreenState.OPPONENT_TURN))
        h.start()
        h.advance(9_000)
        assertTrue(h.status.state != SessionState.STOPPED)
        h.advance(1_500)
        h.assertStopped("Maximum runtime")
        assertEquals(10_000, h.status.activeMillis)
    }

    @Test fun pausedTimeDoesNotCountTowardRuntimeOrTimeouts() = runTest {
        val h = harness(SessionConfig(maxRuntimeMillis = 60_000), Observation.UNKNOWN)
        h.start()
        h.advance(5_000)
        h.pause()
        h.advance(600_000)
        assertEquals(SessionState.PAUSED, h.status.state)
        assertTrue(h.status.activeMillis <= 5_500)
        h.resume()
        h.advance(14_000)
        assertTrue("unknown timeout restarts after resume", h.status.state != SessionState.STOPPED)
        h.advance(3_000)
        h.assertStopped("Timed out")
    }

    @Test fun runtimeLimitReachedDuringSearchSendsNothing() = runTest {
        val h = harness(SessionConfig(maxRuntimeMillis = 1_000))
        h.engine.during = { testScheduler.advanceTimeBy(0) }
        h.engine.choose = { s -> s.geometry.allEdges().first() }
        val slow = SessionController(
            h.adapter, h.engine, h.config, { null }, h.log,
            clock = { testScheduler.currentTime + h.engine.calls * 5_000L },
            engineContext = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler),
        )
        h.adapter.controller = slow
        slow.run()
        assertEquals(1, h.engine.calls)
        assertTrue(h.sent.isEmpty())
        assertEquals("Maximum runtime reached", h.log.stopReason)
    }

    @Test fun waitTimeoutForOpponent() = runTest {
        val h = harness(current = obs(ScreenState.OPPONENT_TURN, emptySet()))
        h.start()
        h.advance(119_000)
        assertEquals(SessionState.WAITING_FOR_OPPONENT, h.status.state)
        h.advance(2_000)
        h.assertStopped("Timed out: Opponent")
        assertEquals(1, h.status.errors)
    }

    @Test fun briefUnknownScreenIsRecovered() = runTest {
        val h = harness(current = obs(ScreenState.OPPONENT_TURN, emptySet()))
        h.registerMoves()
        h.start()
        h.advance(2_000)
        repeat(3) {
            h.adapter.current = Observation.UNKNOWN
            h.advance(14_000)
            h.adapter.current = obs(ScreenState.OPPONENT_TURN, emptySet())
            h.advance(2_000)
        }
        h.adapter.current = myTurn()
        h.advance(5_000)
        assertEquals(1, h.sent.size)
        assertEquals(0, h.status.errors)
        h.end()
    }

    @Test fun unexpectedScreenDuringMatchStops() = runTest {
        for (screen in listOf(ScreenState.HOME, ScreenState.SPLASH, ScreenState.LOADING)) {
            val h = harness(current = obs(ScreenState.OPPONENT_TURN, emptySet()))
            h.start()
            h.advance(2_000)
            h.adapter.current = obs(screen)
            h.advance(2_000)
            h.assertStopped("Unexpected")
            assertTrue(h.sent.isEmpty())
        }
    }

    @Test fun moveThatNeverRegistersIsRetriedOnlyUpToTheLimit() = runTest {
        for (retries in 0..3) {
            val h = harness(SessionConfig(maxRetries = retries))
            h.start()
            h.advance(200_000)
            assertEquals(retries + 1, h.sent.size)
            assertEquals(1, h.sent.map { it.move }.toSet().size)
            h.sent.zipWithNext().forEach { (a, b) -> assertTrue(b.atMillis - a.atMillis >= 5_000) }
            h.assertStopped("did not register")
            assertEquals(0, h.status.movesMade)
        }
    }

    @Test fun noSecondTapWhenTheMoveMayHaveRegistered() = runTest {
        val after = listOf(
            Observation.UNKNOWN,
            obs(ScreenState.OPPONENT_TURN, emptySet()),
            obs(ScreenState.PLAYER_TURN, emptySet(), boardConfidence = 0.5),
            myTurn(edges(7)),
            obs(ScreenState.PLAYER_TURN),
            obs(ScreenState.HOME),
        )
        for (screen in after) {
            val h = harness()
            h.adapter.onExecute = { h.adapter.current = screen; ExecuteResult.Sent }
            h.start()
            h.advance(200_000)
            assertEquals("$screen", 1, h.sent.size)
            h.assertStopped("Could not confirm")
        }
    }

    @Test fun lateRegistrationWithinTimeoutIsNotRetried() = runTest {
        val h = harness()
        h.start()
        h.advance(1_000)
        h.advance(3_500)
        h.adapter.current = obs(ScreenState.OPPONENT_TURN, setOf(h.sent[0].move))
        h.advance(10_000)
        assertEquals(1, h.sent.size)
        assertEquals(1, h.status.movesMade)
        h.end()
    }

    @Test fun repeatedRejectionStops() = runTest {
        val h = harness()
        h.adapter.onExecute = { ExecuteResult.Rejected("nope") }
        h.start()
        h.advance(200_000)
        h.assertStopped("Too many rejected")
        assertEquals(3, h.sent.size)
    }

    @Test fun inconsistentBoardsStopWithoutSending() = runTest {
        val smaller = obs(ScreenState.PLAYER_TURN, emptySet())
        val otherSize = obs(ScreenState.PLAYER_TURN, edges(0, 1), geometry = BoardGeometry(3, 4))
        for (bad in listOf(smaller, otherSize)) {
            val h = harness(current = obs(ScreenState.OPPONENT_TURN, edges(0, 1)))
            h.start()
            h.advance(2_000)
            h.adapter.current = bad
            h.advance(60_000)
            h.assertStopped("inconsistent")
            assertTrue(h.sent.isEmpty())
            assertEquals(3, h.status.errors)
        }
    }

    @Test fun oneInconsistentReadingIsTolerated() = runTest {
        val h = harness(current = obs(ScreenState.OPPONENT_TURN, edges(0, 1)))
        h.registerMoves()
        h.start()
        h.advance(2_000)
        h.adapter.current = obs(ScreenState.OPPONENT_TURN, edges(0))
        h.advance(500)
        h.adapter.current = myTurn(edges(0, 1, 2))
        h.advance(5_000)
        assertEquals(1, h.sent.size)
        assertEquals(1, h.status.errors)
        h.end()
    }

    @Test fun unsafeAtStart() = runTest {
        val h = harness()
        h.unsafe = "Battery low"
        h.start()
        h.advance(1_000)
        h.assertStopped("Battery low")
        assertEquals(0, h.adapter.observeCount)
        assertTrue(h.sent.isEmpty())
    }

    @Test fun unsafeDuringSearch() = runTest {
        val h = harness()
        h.engine.during = { h.unsafe = "Overheating" }
        h.start()
        h.advance(10_000)
        h.assertStopped("Overheating")
        assertTrue(h.sent.isEmpty())
    }

    @Test fun unsafeDuringConfirmationAndWhilePaused() = runTest {
        val h = harness()
        h.adapter.onExecute = { h.unsafe = "Overheating"; ExecuteResult.Sent }
        h.start()
        h.advance(30_000)
        h.assertStopped("Overheating")
        assertEquals(1, h.sent.size)

        val paused = harness()
        paused.pause()
        paused.start()
        paused.advance(1_000)
        paused.unsafe = "Battery low"
        paused.advance(1_000)
        paused.assertStopped("Battery low")
    }
}
