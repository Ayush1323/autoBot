package com.mindinventory.autobot.e2e

import com.mindinventory.autobot.automation.adapters.DevSnapshot
import com.mindinventory.autobot.automation.adapters.DevTestApi
import com.mindinventory.autobot.automation.adapters.DevTestGameAdapter
import com.mindinventory.autobot.automation.session.SessionConfig
import com.mindinventory.autobot.automation.session.SessionController
import com.mindinventory.autobot.core.engine.MinimaxEngine
import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DevTestEndToEndTest {
    private fun api(game: SimulatedGame) = object : DevTestApi {
        override suspend fun snapshot(): DevSnapshot {
            val screen = game.screen
            val outcome = if (screen == ScreenState.MATCH_RESULT) game.outcome else MatchOutcome.UNKNOWN
            return DevSnapshot(screen, game.state, outcome)
        }

        override suspend fun play(move: Edge) = game.play(move)
        override suspend fun restart(): Boolean {
            game.restart()
            return true
        }

        override val restartPermitted = true
    }

    private suspend fun TestScope.play(geometry: BoardGeometry, seed: Int, matches: Int, opponentStarts: Boolean) {
        val game = SimulatedGame(geometry, seed, { testScheduler.currentTime }, opponentStarts)
        val expected = mutableListOf<MatchOutcome>()
        val log = RecordingLog { expected += game.outcome }
        val controller = SessionController(
            DevTestGameAdapter(api(game)), MinimaxEngine(),
            SessionConfig(restartMatches = true, maxMatches = matches, searchMillis = 20), { null }, log,
            clock = { testScheduler.currentTime },
            engineContext = StandardTestDispatcher(testScheduler),
        )
        controller.run()
        val status = controller.status.value
        val label = "$geometry seed $seed"
        assertEquals("$label ${log.problems}", "Match complete", log.stopReason)
        assertEquals(label, matches, status.matches)
        assertEquals(label, expected, log.matches.map { it.outcome })
        assertEquals(label, matches, status.wins + status.losses + status.draws)
        assertEquals(label, matches, game.games)
        assertEquals(label, 0, status.errors)
        assertEquals(label, 0, game.illegalInputs)
        assertEquals(label, game.myMoves.size, status.movesMade)
        assertEquals(label, game.myMoves.size, log.matches.sumOf { it.movesMade })
        assertTrue(label, game.myMoves.isNotEmpty())
    }

    @Test fun smallBoards() = runTest {
        for (seed in 0 until 10) play(BoardGeometry(3, 3), seed, 2, opponentStarts = seed % 2 == 1)
    }

    @Test fun mediumBoards() = runTest {
        for (seed in 0 until 3) play(BoardGeometry(4, 5), seed, 1, opponentStarts = seed % 2 == 1)
    }

    @Test fun referenceSizeBoard() = runTest {
        play(BoardGeometry(8, 6), 1, 1, opponentStarts = false)
    }
}
