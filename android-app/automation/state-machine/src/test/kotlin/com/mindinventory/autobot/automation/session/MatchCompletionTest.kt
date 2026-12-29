package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.ScreenState
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchCompletionTest {
    private val full = GEOMETRY.allEdges().toSet()

    private fun owners(mine: Int) =
        GEOMETRY.allBoxes().mapIndexed { i, box: BoxId -> box to if (i < mine) Player.ME else Player.OPPONENT }.toMap()

    /** Tracks a board, then shows a result screen. */
    private fun TestScope.finishMatch(
        h: Harness,
        last: Observation,
        result: Observation = obs(ScreenState.MATCH_RESULT),
    ) {
        h.adapter.current = last
        h.start()
        h.advance(2_000)
        h.adapter.current = result
        h.advance(2_000)
    }

    @Test fun outcomeFromResultScreen() = runTest {
        for (outcome in listOf(MatchOutcome.WIN, MatchOutcome.LOSS, MatchOutcome.DRAW)) {
            val h = Harness(this)
            finishMatch(h, obs(ScreenState.OPPONENT_TURN, emptySet()), obs(ScreenState.MATCH_RESULT, outcome = outcome))
            assertEquals(outcome, h.log.matches.single().outcome)
            assertEquals(1, h.status.matches)
            assertEquals(if (outcome == MatchOutcome.WIN) 1 else 0, h.status.wins)
            assertEquals(if (outcome == MatchOutcome.LOSS) 1 else 0, h.status.losses)
            assertEquals(if (outcome == MatchOutcome.DRAW) 1 else 0, h.status.draws)
            assertEquals("Match complete", h.log.stopReason)
        }
    }

    @Test fun outcomeFromOwners() = runTest {
        val expected = mapOf(4 to MatchOutcome.WIN, 3 to MatchOutcome.WIN, 2 to MatchOutcome.DRAW, 1 to MatchOutcome.LOSS)
        for ((mine, outcome) in expected) {
            val h = Harness(this)
            finishMatch(h, obs(ScreenState.OPPONENT_TURN, full, owners = owners(mine)))
            assertEquals(outcome, h.log.matches.single().outcome)
        }
    }

    /** The result came before the last box had its color, as on 2026-12-28 at 18:01 with 61-60. */
    @Test fun theLastBoxCountsForWhoClosedIt() = runTest {
        val last = BoxId(0, 0)
        val line = GEOMETRY.edgesOf(last).first()
        val before = owners(3) - last
        val h = Harness(this)
        h.adapter.current = obs(ScreenState.PLAYER_TURN, full - line, owners = before)
        h.adapter.onExecute = {
            h.adapter.current = obs(ScreenState.PLAYER_TURN, full, owners = before)
            ExecuteResult.Sent
        }
        h.start()
        h.advance(3_000)
        assertEquals(listOf(line), h.sent.map { it.move })
        h.adapter.current = obs(ScreenState.MATCH_RESULT)
        h.advance(2_000)
        assertEquals(MatchOutcome.WIN, h.log.matches.single().outcome)
    }

    /** Two boxes each, but the first one had a gift in it while it was open. */
    @Test fun giftsDecideTheOutcome() = runTest {
        val gift = BoxId(0, 0)
        val open = obs(ScreenState.OPPONENT_TURN, full - GEOMETRY.edgesOf(gift).first())
        val h = Harness(this)
        h.adapter.current = open.copy(board = open.board!!.copy(specials = listOf(SpecialElement(SpecialType.GIFT, gift))))
        h.start()
        h.advance(2_000)
        h.adapter.current = obs(ScreenState.OPPONENT_TURN, full, owners = owners(2))
        h.advance(2_000)
        h.adapter.current = obs(ScreenState.MATCH_RESULT)
        h.advance(2_000)
        assertEquals(MatchOutcome.WIN, h.log.matches.single().outcome)
    }

    @Test fun incompleteBoardGivesUnknownOutcome() = runTest {
        val h = Harness(this)
        finishMatch(h, obs(ScreenState.OPPONENT_TURN, edges(0)))
        assertEquals(MatchOutcome.UNKNOWN, h.log.matches.single().outcome)
    }

    @Test fun lowConfidenceResultScreenIsIgnored() = runTest {
        val h = Harness(this)
        finishMatch(h, obs(ScreenState.OPPONENT_TURN, full), obs(ScreenState.MATCH_RESULT, confidence = 0.5))
        assertTrue(h.log.matches.isEmpty())
        h.end()
    }

    @Test fun resultWithoutTrackedMatchIsNotRecorded() = runTest {
        val h = Harness(this)
        h.adapter.restartAllowed = true
        h.adapter.current = obs(ScreenState.MATCH_RESULT, outcome = MatchOutcome.WIN)
        h.start()
        h.advance(200_000)
        assertTrue(h.log.matches.isEmpty())
        assertEquals(0, h.adapter.restarts)
    }

    @Test fun matchEndingOnOurOwnMove() = runTest {
        val h = Harness(this)
        h.adapter.current = myTurn()
        h.adapter.onExecute = {
            h.adapter.current = obs(ScreenState.MATCH_RESULT, outcome = MatchOutcome.WIN)
            ExecuteResult.Sent
        }
        h.start()
        h.advance(10_000)
        val record = h.log.matches.single()
        assertEquals(1, record.movesMade)
        assertEquals(7, record.averageEvalMillis)
        assertEquals(1.0, record.averageConfidence, 1e-9)
        assertEquals(1, h.status.wins)
    }

    private fun TestScope.restarting(config: SessionConfig, canRestart: Boolean): Harness {
        val h = Harness(this, config)
        h.adapter.restartAllowed = canRestart
        h.adapter.onRestart = { h.adapter.current = obs(ScreenState.OPPONENT_TURN, emptySet()) }
        h.adapter.current = obs(ScreenState.OPPONENT_TURN, emptySet())
        h.start()
        repeat(6) {
            h.advance(2_000)
            h.adapter.current = obs(ScreenState.MATCH_RESULT)
            h.advance(2_000)
        }
        return h
    }

    @Test fun noRestartUnlessEnabledAndPermitted() = runTest {
        for (h in listOf(
            restarting(SessionConfig(restartMatches = false, maxMatches = 5), canRestart = true),
            restarting(SessionConfig(restartMatches = true, maxMatches = 5), canRestart = false),
            restarting(SessionConfig(restartMatches = true, maxMatches = 1), canRestart = true),
        )) {
            assertEquals(0, h.adapter.restarts)
            assertEquals(1, h.status.matches)
            assertEquals(SessionState.STOPPED, h.status.state)
        }
    }

    @Test fun restartsUpToMaxMatches() = runTest {
        val h = restarting(SessionConfig(restartMatches = true, maxMatches = 3), canRestart = true)
        assertEquals(2, h.adapter.restarts)
        assertEquals(3, h.status.matches)
        assertEquals(3, h.log.matches.size)
        assertEquals(SessionState.STOPPED, h.status.state)
        assertEquals(0, h.status.errors)
    }

    @Test fun staysForTheNextMatchWithoutSendingRestartInput() = runTest {
        val h = restarting(SessionConfig(stayForNextMatch = true), canRestart = false)
        assertEquals(0, h.adapter.restarts)
        assertEquals(1, h.status.matches)
        assertEquals(SessionState.WAITING, h.status.state)
        h.end()
    }

    /** A line can vanish (blink, power-up). A steady new reading is then played, not treated as an error. */
    @Test fun aSteadyChangedBoardIsAccepted() = runTest {
        val h = Harness(this, SessionConfig(acceptChangedBoardAfter = 3))
        h.adapter.current = obs(ScreenState.OPPONENT_TURN, edges(0, 1))
        h.start()
        h.advance(2_000)
        h.adapter.current = myTurn(edges(0))
        h.advance(4_000)
        assertEquals(1, h.sent.size)
        assertEquals(0, h.status.errors)
        h.end()
    }

    @Test fun failedRestartStops() = runTest {
        val h = Harness(this, SessionConfig(restartMatches = true, maxMatches = 3))
        h.adapter.restartAllowed = true
        h.adapter.restartSucceeds = false
        finishMatch(h, obs(ScreenState.OPPONENT_TURN, emptySet()))
        assertEquals("Could not restart the match", h.log.stopReason)
        assertEquals(1, h.status.errors)
    }

    /** Restart is input to the game, so it must obey pause and stop like a move does. */
    private fun TestScope.restartAfter(event: (Harness) -> Unit): Harness {
        val h = Harness(this, SessionConfig(restartMatches = true, maxMatches = 3))
        h.adapter.restartAllowed = true
        h.log.onMatch = { event(h) }
        finishMatch(h, obs(ScreenState.OPPONENT_TURN, emptySet()))
        return h
    }

    @Test fun noRestartWhilePaused() = runTest {
        val h = restartAfter { it.pause() }
        assertEquals("restart input was sent while paused", 0, h.adapter.restarts)
        h.end()
    }

    @Test fun noRestartAfterStop() = runTest {
        val h = restartAfter { it.controller.stop() }
        assertEquals("restart input was sent after stop()", 0, h.adapter.restarts)
        h.end()
    }

    @Test fun noRestartAfterEmergencyStop() = runTest {
        val h = restartAfter { it.controller.emergencyStop() }
        assertEquals("restart input was sent after emergencyStop()", 0, h.adapter.restarts)
    }
}
