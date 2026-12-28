package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge

data class MoveResult(val state: BoardState, val completed: List<BoxId>) {
    val extraTurn: Boolean get() = completed.isNotEmpty()
}

/** Standard Dots and Boxes rules. Special mechanics are not applied. */
object Rules {
    fun legalMoves(state: BoardState): List<Edge> = state.geometry.allEdges().filter { it !in state.occupied }

    fun isLegal(state: BoardState, edge: Edge): Boolean = edge in state.geometry && edge !in state.occupied

    fun sidesDrawn(state: BoardState, box: BoxId): Int = state.geometry.edgesOf(box).count { it in state.occupied }

    /** Completing one or more boxes gives the mover those boxes and another turn. */
    fun apply(state: BoardState, edge: Edge): MoveResult {
        require(isLegal(state, edge)) { "Illegal move $edge" }
        val occupied = state.occupied + edge
        val completed = state.geometry.boxesOf(edge).filter { box ->
            state.geometry.edgesOf(box).all { it in occupied }
        }
        val owners = state.owners + completed.associateWith { state.toMove }
        val next = if (completed.isEmpty()) state.toMove.other() else state.toMove
        return MoveResult(state.copy(occupied = occupied, owners = owners, toMove = next), completed)
    }

    fun isGameOver(state: BoardState): Boolean = state.occupied.size == state.geometry.edgeCount
}
