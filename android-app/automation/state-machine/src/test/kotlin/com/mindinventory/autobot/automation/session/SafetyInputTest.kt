package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** No input on anything uncertain. */
class SafetyInputTest {
    private fun TestScope.run(current: Observation, millis: Long = 200_000): Harness {
        val h = Harness(this)
        h.adapter.current = current
        h.start()
        h.advance(millis)
        return h
    }

    private fun Harness.assertNothingSentAndStopped(reasonPart: String) {
        assertTrue("sent ${sent.size}", sent.isEmpty())
        assertEquals(SessionState.STOPPED, status.state)
        assertTrue("reason ${log.stopReason}", log.stopReason!!.contains(reasonPart))
        assertEquals(1, log.finished)
    }

    @Test fun unknownScreen() = runTest {
        val h = run(Observation.UNKNOWN)
        h.assertNothingSentAndStopped("Timed out: Waiting for a match board")
        assertEquals(1, h.status.errors)
        assertEquals(0, h.engine.calls)
    }

    @Test fun lowScreenConfidence() = runTest {
        run(obs(ScreenState.PLAYER_TURN, emptySet(), confidence = 0.849))
            .assertNothingSentAndStopped("Waiting for a match board")
    }

    @Test fun nanConfidence() = runTest {
        run(obs(ScreenState.PLAYER_TURN, emptySet(), confidence = Double.NaN)).assertNothingSentAndStopped("Timed out")
    }

    @Test fun lowBoardConfidence() = runTest {
        run(obs(ScreenState.PLAYER_TURN, emptySet(), boardConfidence = 0.5))
            .assertNothingSentAndStopped("Board not clear yet")
    }

    @Test fun missingBoard() = runTest {
        run(obs(ScreenState.PLAYER_TURN)).assertNothingSentAndStopped("Board not clear yet")
    }

    @Test fun nonTurnScreensNeverSendAndTimeOut() = runTest {
        for (state in ScreenState.entries - ScreenState.PLAYER_TURN) {
            val h = run(obs(state, emptySet()))
            h.assertNothingSentAndStopped("Timed out")
            assertEquals("$state", 0, h.engine.calls)
        }
    }

    @Test fun fullBoardNeverSends() = runTest {
        run(myTurn(GEOMETRY.allEdges().toSet())).assertNothingSentAndStopped("Board full")
    }

    @Test fun boardThatKeepsChangingNeverSends() = runTest {
        val h = Harness(this)
        h.adapter.script = { myTurn(if (it % 2 == 0) edges(0) else edges(0, 1)) }
        h.start()
        h.advance(200_000)
        h.assertNothingSentAndStopped("Board still changing")
    }

    @Test fun secondReadingUncertainNeverSends() = runTest {
        for (second in listOf(
            Observation.UNKNOWN,
            obs(ScreenState.OPPONENT_TURN, emptySet()),
            obs(ScreenState.PLAYER_TURN, emptySet(), confidence = 0.5),
            obs(ScreenState.PLAYER_TURN, emptySet(), boardConfidence = 0.5),
        )) {
            val h = Harness(this)
            h.adapter.script = { if (it % 2 == 0) myTurn() else second }
            h.start()
            h.advance(200_000)
            assertTrue("$second", h.sent.isEmpty())
            h.end()
        }
    }

    @Test fun sendsOnceOnTwoAgreeingReadings() = runTest {
        val h = Harness(this)
        h.adapter.current = myTurn()
        h.registerMoves()
        h.start()
        h.advance(10_000)
        assertEquals(1, h.sent.size)
        assertEquals(SessionState.MAKING_MOVE, h.sent[0].state)
        assertEquals(1, h.status.movesMade)
        assertEquals(SessionState.WAITING_FOR_OPPONENT, h.status.state)
        assertEquals(0, h.status.errors)
        h.end()
    }

    @Test fun extraTurnIsPlayed() = runTest {
        val h = Harness(this)
        h.adapter.current = myTurn()
        h.adapter.onExecute = { move ->
            val occupied = h.adapter.current.board!!.occupied + move
            h.adapter.current =
                if (occupied.size < 3) myTurn(occupied) else obs(ScreenState.OPPONENT_TURN, occupied)
            ExecuteResult.Sent
        }
        h.start()
        h.advance(30_000)
        assertEquals(3, h.sent.size)
        assertEquals(3, h.sent.map { it.move }.toSet().size)
        assertEquals(3, h.status.movesMade)
        assertEquals(0, h.status.errors)
        h.end()
    }

    @Test fun boardThatChangesDuringSearchIsNotPlayedOnStaleAnalysis() = runTest {
        val h = Harness(this)
        h.adapter.current = myTurn()
        h.registerMoves()
        // While the engine thinks, a different edge appears: the analysis no longer matches the screen.
        h.engine.during = { if (h.engine.calls == 1) h.adapter.current = myTurn(edges(5)) }
        h.start()
        h.advance(10_000)
        assertTrue(h.sent.isNotEmpty())
        val first = h.sent.first()
        assertTrue(
            "move was sent without re-reading the board after the search; screen then showed " +
                "${h.adapter.current.board?.occupied}",
            first.basis.board!!.occupied == edges(5),
        )
        h.end()
    }

    @Test fun illegalEngineMoveIsNeverSent() = runTest {
        for (bad in listOf<Edge>(GEOMETRY.edgeAt(0), Edge(GEOMETRY.edgeAt(0).orientation, 99, 0))) {
            val h = Harness(this)
            h.adapter.current = myTurn(edges(0))
            h.engine.choose = { bad }
            h.start()
            h.advance(10_000)
            h.assertNothingSentAndStopped("Unexpected failure")
        }
    }
}
