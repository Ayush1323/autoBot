package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Player

/** Effects of the power cards, as recorded in matches (docs/SPECIAL_MECHANICS.md). */
object CardRules {
    /** The board after [state]'s player used the soldier on [box]. */
    fun blast(state: BoardState, box: BoxId): BoardState {
        val lines = state.geometry.edgesOf(box).toSet()
        return state.copy(
            occupied = state.occupied - lines,
            owners = state.owners.filterKeys { b -> state.geometry.edgesOf(b).none { it in lines } },
        )
    }

    /** The board after [state]'s player took [box] with the masked man. */
    fun steal(state: BoardState, box: BoxId): BoardState {
        require(state.owners[box] == state.toMove.other()) { "$box does not belong to the opponent" }
        return state.copy(owners = state.owners + (box to state.toMove))
    }

    /**
     * Points gained by blasting [box] and then drawing the same lines again, or null if that cannot be
     * done within the turn. It can when at least three of the boxes around are complete: each of their
     * lines wins a box and so keeps the turn, and the last line wins [box] itself.
     */
    fun blastGain(state: BoardState, box: BoxId): Int? {
        if (box !in state.owners) return null
        val around = state.geometry.edgesOf(box).flatMap { state.geometry.boxesOf(it) }.filter { it != box }
        if (around.count { it in state.owners } < 3) return null
        return (around + box).sumOf { b ->
            when (state.owners[b]) {
                // Whether a gift pays again is not known, so a box won back counts as one point.
                Player.ME, Player.OPPONENT -> if (state.owners[b] == state.toMove) 1 - state.pointsOf(b) else state.pointsOf(b) + 1
                null -> 0
            }
        }
    }
}
