package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PauseStopTest {
    private fun TestScope.playing(config: SessionConfig = SessionConfig()) = Harness(this, config).apply {
        adapter.current = myTurn()
        registerMoves()
    }

    @Test fun pauseBeforeRunSendsNothing() = runTest {
        val h = playing()
        h.pause()
        h.start()
        h.advance(3_600_000)
        assertEquals(SessionState.PAUSED, h.status.state)
        assertEquals(0, h.adapter.observeCount)
        assertTrue(h.sent.isEmpty())
        h.resume()
        h.advance(5_000)
        assertEquals(1, h.sent.size)
        h.end()
    }

    @Test fun pauseBetweenTheTwoReadings() = runTest {
        val h = playing()
        h.start()
        h.advance(100)
        h.pause()
        h.advance(60_000)
        assertTrue(h.sent.isEmpty())
        h.end()
    }

    @Test fun pauseDuringSearch() = runTest {
        val h = playing()
        h.engine.during = { if (h.engine.calls == 1) h.pause() }
        h.start()
        h.advance(600_000)
        assertEquals(SessionState.PAUSED, h.status.state)
        assertTrue(h.sent.isEmpty())
        h.resume()
        h.advance(10_000)
        assertEquals(1, h.sent.size)
        assertEquals(2, h.engine.calls)
        h.end()
    }

    @Test fun pauseDuringConfirmationSendsNothing() = runTest {
        val h = playing()
        // The move never registers.
        h.adapter.onExecute = { h.pause(); ExecuteResult.Sent }
        h.start()
        h.advance(600_000)
        assertEquals(SessionState.PAUSED, h.status.state)
        assertEquals(1, h.sent.size)
        h.end()
    }

    @Test fun moveRegisteredWhilePausedIsNotRepeated() = runTest {
        val h = playing()
        h.adapter.onExecute = { h.pause(); ExecuteResult.Sent }
        h.start()
        h.advance(10_000)
        h.adapter.current = obs(ScreenState.OPPONENT_TURN, setOf(h.sent[0].move))
        h.resume()
        h.advance(10_000)
        assertEquals(1, h.sent.size)
        h.end()
    }

    @Test fun shortPauseDuringConfirmationDoesNotTapASlowMoveTwice() = runTest {
        val h = playing()
        var registerAt = Long.MAX_VALUE
        h.adapter.onExecute = { registerAt = testScheduler.currentTime + 3_000; ExecuteResult.Sent }
        h.adapter.script = {
            if (testScheduler.currentTime >= registerAt) obs(ScreenState.OPPONENT_TURN, setOf(h.sent[0].move))
            else myTurn()
        }
        h.start()
        h.advance(1_000)
        assertEquals(1, h.sent.size)
        h.pause()
        h.advance(600)
        h.resume()
        h.advance(20_000)
        assertEquals("the same move was tapped again while it was still registering", 1, h.sent.size)
        h.end()
    }

    @Test fun stopDuringSearch() = runTest {
        val h = playing()
        h.engine.during = { h.controller.stop() }
        h.start()
        h.advance(10_000)
        assertTrue(h.sent.isEmpty())
        assertEquals(SessionState.STOPPED, h.status.state)
        assertEquals("Stopped by user", h.log.stopReason)
        assertEquals(0, h.status.errors)
    }

    @Test fun emergencyStopDuringSearch() = runTest {
        val h = playing()
        h.engine.during = { h.controller.emergencyStop() }
        h.start()
        h.advance(10_000)
        assertTrue(h.sent.isEmpty())
        assertEquals(SessionState.STOPPED, h.status.state)
        assertEquals("Emergency stop", h.log.stopReason)
        assertEquals(1, h.log.finished)
        assertTrue(h.job.isCompleted && !h.job.isCancelled)
    }

    @Test fun emergencyStopDuringConfirmationAndWaits() = runTest {
        val h = playing()
        h.adapter.onExecute = { ExecuteResult.Sent }
        h.start()
        h.advance(1_200)
        assertEquals(1, h.sent.size)
        h.controller.emergencyStop()
        testScheduler.runCurrent()
        assertEquals("stops without waiting for a poll", SessionState.STOPPED, h.status.state)
        h.advance(60_000)
        assertEquals(1, h.sent.size)
    }

    @Test fun emergencyStopBeforeRun() = runTest {
        val h = playing()
        h.controller.emergencyStop()
        h.start()
        h.advance(10_000)
        assertTrue(h.sent.isEmpty())
        assertEquals(0, h.adapter.observeCount)
        assertEquals(SessionState.STOPPED, h.status.state)
        assertEquals("Emergency stop", h.log.stopReason)
    }

    @Test fun emergencyStopWhilePaused() = runTest {
        val h = playing()
        h.pause()
        h.start()
        h.advance(1_000)
        h.controller.emergencyStop()
        testScheduler.runCurrent()
        assertEquals(SessionState.STOPPED, h.status.state)
    }

    @Test fun callerCancellationStillRecordsTheSession() = runTest {
        val h = playing()
        h.adapter.current = Observation.UNKNOWN
        h.start()
        h.advance(1_000)
        h.job.cancelAndJoin()
        assertEquals(SessionState.STOPPED, h.status.state)
        assertEquals(1, h.log.finished)
    }

    @Test(expected = IllegalStateException::class) fun controllerCannotRunTwice() = runTest {
        val h = playing()
        h.controller.emergencyStop()
        h.controller.run()
        h.controller.run()
    }
}
