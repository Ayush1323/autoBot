package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard

/** Effects of the power cards, as recorded in matches (docs/SPECIAL_MECHANICS.md). */
object CardRules {
    /** The board after [state]'s player used the soldier on [box]. */
    fun blast(state: BoardState, box: BoxId): BoardState = erase(state, state.geometry.edgesOf(box).toSet())

    /** The board without [lines]. Every box that loses one has no owner any more. */
    fun erase(state: BoardState, lines: Set<Edge>): BoardState = state.copy(
        occupied = state.occupied - lines,
        owners = state.owners.filterKeys { b -> state.geometry.edgesOf(b).none { it in lines } },
    )

    /** What a bull erases when it runs through [box]: the upright lines of its row (orange) or the level ones of its column (blue). */
    fun bullLines(state: BoardState, card: PowerCard, box: BoxId): Set<Edge> = when (card) {
        PowerCard.ORANGE_BULL -> (0..state.geometry.boxCols).map { Edge(Orientation.VERTICAL, box.row, it) }
        PowerCard.BLUE_BULL -> (0..state.geometry.boxRows).map { Edge(Orientation.HORIZONTAL, it, box.col) }
        else -> throw IllegalArgumentException("$card is not a bull")
    }.toSet()

    /**
     * A box of the row or column that the game chooses for a bull: the one where the other player has the most points without a
     * shield. So it was in the four recorded uses whose points are known; among equals the one that costs the player most is expected.
     */
    fun bullTarget(state: BoardState, card: PowerCard): BoxId? {
        fun hit(box: BoxId, owner: Player) = bullLines(state, card, box).flatMap(state.geometry::boxesOf).toSet()
            .filter { state.owners[it] == owner && it !in state.shielded }.sumOf(state::pointsOf)
        return state.owners.filterValues { it == state.toMove.other() }.keys.filter { it !in state.shielded }
            .maxWithOrNull(compareBy({ hit(it, state.toMove.other()) }, { hit(it, state.toMove) }))
    }

    /** The board after [state]'s player used the penguin on [box], which lacks two lines. */
    fun deliver(state: BoardState, box: BoxId): BoardState {
        val missing = state.geometry.edgesOf(box).filter { it !in state.occupied }
        require(missing.size == 2) { "$box does not lack two lines" }
        return missing.fold(state) { s, e -> Rules.apply(s, e).state.copy(toMove = state.toMove) }
    }

    /**
     * The open boxes that a fox closes when it starts from [box]: below it (black) or to the right of it (orange), up to the edge of the
     * board, also behind closed boxes of the player. Empty if it cannot start there: the game offers only closed boxes of the player whose
     * next box is open. Whether a fox closes boxes behind one of the other player was not seen, so those are not counted.
     */
    fun foxBoxes(state: BoardState, card: PowerCard, box: BoxId): List<BoxId> {
        val way = when (card) {
            PowerCard.BLACK_FOX -> (box.row + 1 until state.geometry.boxRows).map { BoxId(it, box.col) }
            PowerCard.ORANGE_FOX -> (box.col + 1 until state.geometry.boxCols).map { BoxId(box.row, it) }
            else -> throw IllegalArgumentException("$card is not a fox")
        }
        if (state.owners[box] != state.toMove || box in state.shielded || way.isEmpty() || way.first() in state.owners) return emptyList()
        return way.takeWhile { state.owners[it] != state.toMove.other() }.filter { it !in state.owners }
    }

    /** The board after [state]'s player used a fox from [box]. Its lines can complete boxes beside its way too. */
    fun run(state: BoardState, card: PowerCard, box: BoxId): BoardState {
        val closed = foxBoxes(state, card, box)
        require(closed.isNotEmpty()) { "A fox cannot start from $box" }
        return closed.flatMap(state.geometry::edgesOf).distinct().filter { it !in state.occupied }
            .fold(state) { s, e -> Rules.apply(s, e).state.copy(toMove = state.toMove) }
    }

    /**
     * The line that the game erases for the archer: beside it the other player has the most points without a shield. So it was in
     * the four recorded uses in Mexico whose points are known, three times not the line that was tapped.
     */
    fun archerTarget(state: BoardState): Edge? {
        fun hit(line: Edge) = state.geometry.boxesOf(line)
            .filter { state.owners[it] == state.toMove.other() && it !in state.shielded }.sumOf(state::pointsOf)
        return state.geometry.allEdges().filter { it in state.occupied && hit(it) > 0 }.maxByOrNull(::hit)
    }

    /**
     * Points gained by erasing [line] with the archer and drawing it again, which wins the complete boxes beside it, or
     * null if there is none.
     */
    fun shotGain(state: BoardState, line: Edge): Int? {
        val boxes = state.geometry.boxesOf(line).filter { it in state.owners }
        if (line !in state.occupied || boxes.isEmpty() || boxes.any { it in state.shielded }) return null
        return boxes.sumOf { wonAgain(state, it) }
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
        if (around.count { it in state.owners } < 3 || (around + box).any { it in state.shielded }) return null
        return (around + box).sumOf { wonAgain(state, it) }
    }

    /** What it changes when [b] loses its owner and [state]'s player wins it again. */
    private fun wonAgain(state: BoardState, b: BoxId): Int {
        // A box with a picture pays its points again. Whether a gift does is not known, so it counts as one point.
        val again = state.values[b] ?: 1
        return when (state.owners[b]) {
            null -> 0
            state.toMove -> again - state.pointsOf(b)
            else -> again + state.pointsOf(b)
        }
    }
}
