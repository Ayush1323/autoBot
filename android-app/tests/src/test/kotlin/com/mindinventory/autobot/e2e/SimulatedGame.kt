package com.mindinventory.autobot.e2e

import com.mindinventory.autobot.automation.session.LogLevel
import com.mindinventory.autobot.automation.session.MatchRecord
import com.mindinventory.autobot.automation.session.SessionLog
import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.ScreenState
import com.mindinventory.autobot.core.rules.Rules
import kotlin.random.Random

/**
 * Standard rules against a simple opponent (takes any box, otherwise avoids third sides, otherwise
 * random). Time comes from [now]; the opponent moves one edge every [thinkMillis]. The finished board
 * stays visible for [finalBoardMillis] before the result screen.
 */
class SimulatedGame(
    private val geometry: BoardGeometry,
    seed: Int,
    private val now: () -> Long,
    private val opponentStarts: Boolean = false,
    private val thinkMillis: Long = 1_300,
    private val finalBoardMillis: Long = 2_000,
) {
    private val random = Random(seed)
    var state = fresh()
        private set
    private var changedAt = 0L
    val myMoves = mutableListOf<Edge>()
    var illegalInputs = 0
    var games = 1

    private fun fresh() = BoardState(geometry, toMove = if (opponentStarts) Player.OPPONENT else Player.ME)

    fun advance() {
        while (!Rules.isGameOver(state) && state.toMove == Player.OPPONENT && now() - changedAt >= thinkMillis) {
            state = Rules.apply(state, opponentMove()).state
            changedAt += thinkMillis
        }
    }

    private fun opponentMove(): Edge {
        val legal = Rules.legalMoves(state)
        legal.firstOrNull { e -> geometry.boxesOf(e).any { Rules.sidesDrawn(state, it) == 3 } }?.let { return it }
        val safe = legal.filter { e -> geometry.boxesOf(e).none { Rules.sidesDrawn(state, it) == 2 } }
        return (safe.ifEmpty { legal }).random(random)
    }

    val screen: ScreenState
        get() {
            advance()
            if (Rules.isGameOver(state) && now() - changedAt >= finalBoardMillis) return ScreenState.MATCH_RESULT
            return if (state.toMove == Player.ME) ScreenState.PLAYER_TURN else ScreenState.OPPONENT_TURN
        }

    fun play(edge: Edge): Boolean {
        advance()
        if (state.toMove != Player.ME || !Rules.isLegal(state, edge)) {
            illegalInputs++
            return false
        }
        myMoves += edge
        state = Rules.apply(state, edge).state
        changedAt = now()
        return true
    }

    fun restart() {
        games++
        state = fresh()
        changedAt = now()
    }

    val outcome: MatchOutcome
        get() {
            val mine = state.owners.values.count { it == Player.ME }
            val theirs = state.owners.size - mine
            return if (mine > theirs) MatchOutcome.WIN else if (mine < theirs) MatchOutcome.LOSS else MatchOutcome.DRAW
        }
}

class RecordingLog(private val onMatch: (MatchRecord) -> Unit = {}) : SessionLog {
    val problems = mutableListOf<String>()
    val matches = mutableListOf<MatchRecord>()
    var stopReason = ""

    override suspend fun event(sessionId: String, level: LogLevel, message: String) {
        if (level != LogLevel.INFO) problems += message
    }

    override suspend fun matchFinished(record: MatchRecord) {
        matches += record
        onMatch(record)
    }

    override suspend fun sessionFinished(sessionId: String, activeMillis: Long, stopReason: String) {
        this.stopReason = stopReason
    }
}
