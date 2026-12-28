package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Edge

data class SearchBudget(val maxMillis: Long = 1_000, val maxNodes: Long = 2_000_000, val maxDepth: Int = 64)

/**
 * [score] is the expected net boxes (mover minus opponent) from this position onward.
 * It is exact only when [exact] is true; otherwise it is a heuristic estimate.
 */
data class MoveDecision(
    val move: Edge,
    val score: Int,
    val exact: Boolean,
    val depthReached: Int,
    val nodes: Long,
    val elapsedMillis: Long,
)

interface StrategyEngine {
    /** Chooses a legal move for state.toMove. Throws IllegalArgumentException if the game is over. */
    fun chooseMove(state: BoardState, budget: SearchBudget = SearchBudget()): MoveDecision
}
