package com.mindinventory.autobot.automation.adapters

import com.mindinventory.autobot.automation.session.ExecuteResult
import com.mindinventory.autobot.automation.session.GameAdapter
import com.mindinventory.autobot.automation.session.Observation
import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.ScreenClassification
import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class DevSnapshot(val screen: ScreenState, val board: BoardState?, val outcome: MatchOutcome = MatchOutcome.UNKNOWN)

/** To be implemented against a test interface that the game's developer provides. None ships here. */
interface DevTestApi {
    suspend fun snapshot(): DevSnapshot
    suspend fun play(move: Edge): Boolean
    suspend fun restart(): Boolean
    val restartPermitted: Boolean
}

class DevTestGameAdapter(private val api: DevTestApi) : GameAdapter {
    override suspend fun observe(): Observation {
        val s = api.snapshot()
        val board = s.board?.let {
            BoardObservation(it.geometry, it.occupied, it.owners, it.specials, emptyList(), 1.0)
        }
        return Observation(ScreenClassification(s.screen, 1.0), board, s.outcome)
    }

    override suspend fun execute(move: Edge, stillAllowed: () -> Boolean): ExecuteResult {
        val s = api.snapshot()
        val board = s.board
        if (s.screen != ScreenState.PLAYER_TURN || board == null || move !in board.geometry || move in board.occupied) {
            return ExecuteResult.Rejected("Move is not legal now")
        }
        currentCoroutineContext().ensureActive()
        if (!stillAllowed()) return ExecuteResult.Interrupted
        return if (api.play(move)) ExecuteResult.Sent else ExecuteResult.Rejected("Test interface refused the move")
    }

    override val canRestart: Boolean get() = api.restartPermitted

    override suspend fun restart(): Boolean = api.restartPermitted && api.restart()
}
