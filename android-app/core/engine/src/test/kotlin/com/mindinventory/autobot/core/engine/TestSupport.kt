package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
import kotlin.random.Random

fun h(row: Int, col: Int) = Edge(Orientation.HORIZONTAL, row, col)
fun v(row: Int, col: Int) = Edge(Orientation.VERTICAL, row, col)

/** A state in which every edge except [open] is drawn. */
fun allBut(geometry: BoardGeometry, vararg open: Edge) =
    BoardState(geometry, geometry.allEdges().toSet() - open.toSet())

fun randomState(geometry: BoardGeometry, open: Int, random: Random): BoardState =
    BoardState(geometry, geometry.allEdges().shuffled(random).drop(open).toSet())

/** [state] with a gift in each box with probability [share]. */
fun withGifts(state: BoardState, share: Double, random: Random) = state.copy(
    specials = state.geometry.allBoxes().filter { random.nextDouble() < share }.map { SpecialElement(SpecialType.GIFT, it) },
)

/** [state] with the points of the disco arena: of 35 boxes about 11 cost a point and the others are worth 2, 3 or 4. */
fun withValues(state: BoardState, random: Random) = state.copy(
    values = state.geometry.allBoxes().associateWith {
        when (random.nextInt(35)) {
            in 0..10 -> -1
            in 11..20 -> 2
            in 21..28 -> 3
            else -> 4
        }
    },
)

/** [state] with x1 to x3 for every row and column, as in the arena above 1600 trophies: a box is worth their product. */
fun withMultipliers(state: BoardState, random: Random): BoardState {
    val rows = List(state.geometry.boxRows) { 1 + random.nextInt(3) }
    val cols = List(state.geometry.boxCols) { 1 + random.nextInt(3) }
    return state.copy(values = state.geometry.allBoxes().associateWith { rows[it.row] * cols[it.col] })
}

/** [state] with +1 to +3 for every row and column and five skulls, as in the Mexico arena: a box is worth both numbers together. */
fun withSums(state: BoardState, random: Random, skulls: Int = 5): BoardState = state.copy(
    values = sums(state.geometry, random),
    specials = state.geometry.allBoxes().shuffled(random).take(skulls).map { SpecialElement(SpecialType.SKULL, it) },
)

fun sums(geometry: BoardGeometry, random: Random): Map<BoxId, Int> {
    val rows = List(geometry.boxRows) { 1 + random.nextInt(3) }
    val cols = List(geometry.boxCols) { 1 + random.nextInt(3) }
    return geometry.allBoxes().associateWith { rows[it.row] + cols[it.col] }
}

/**
 * The board after [state]'s player used the phoenix: in one row or column of boxes, up to four lines are drawn that leave
 * boxes with a single missing line, as many as possible. That fits the five recorded uses; which of several equal ones is not known.
 */
fun phoenix(state: BoardState): BoardState {
    val g = state.geometry
    fun missing(b: BoxId, lines: Set<Edge>) = g.edgesOf(b).filter { it !in lines }
    val lanes = g.allBoxes().groupBy { it.row }.values + g.allBoxes().groupBy { it.col }.values
    val best = lanes.map { lane ->
        var lines = state.occupied
        repeat(4) {
            val next = lane.filter { missing(it, lines).size == 2 }.flatMap { missing(it, lines) }.distinct()
                .filter { e -> g.boxesOf(e).none { missing(it, lines).size == 1 } }
                .maxByOrNull { e -> g.boxesOf(e).count { missing(it, lines).size == 2 } } ?: return@repeat
            lines = lines + next
        }
        lines
    }.maxBy { lines -> g.allBoxes().count { missing(it, lines).size == 1 } }
    return state.copy(occupied = best)
}

/** Independent exhaustive solver with no pruning or chain knowledge. Small boards only. */
class BruteForce(
    private val geometry: BoardGeometry, specials: List<SpecialElement> = emptyList(), values: Map<BoxId, Int> = emptyMap(),
) {
    private val points = BoardState(geometry, specials = specials, values = values).let { s -> geometry.allBoxes().map(s::pointsOf) }
    private val boxMasks = geometry.allBoxes().map { box ->
        geometry.edgesOf(box).fold(0) { m, e -> m or (1 shl geometry.indexOf(e)) }
    }.toIntArray()
    private val full = (1 shl geometry.edgeCount) - 1
    private val memo = HashMap<Int, Int>()

    fun mask(state: BoardState) = state.occupied.fold(0) { m, e -> m or (1 shl geometry.indexOf(e)) }

    fun moveValue(mask: Int, edge: Int): Int {
        val next = mask or (1 shl edge)
        val completed = boxMasks.indices.filter { b -> boxMasks[b] and (1 shl edge) != 0 && next and boxMasks[b] == boxMasks[b] }
        return if (completed.isNotEmpty()) completed.sumOf { points[it] } + value(next) else -value(next)
    }

    fun value(mask: Int): Int {
        if (mask == full) return 0
        memo[mask]?.let { return it }
        var best = Int.MIN_VALUE
        for (e in 0 until geometry.edgeCount) if (mask and (1 shl e) == 0) best = maxOf(best, moveValue(mask, e))
        memo[mask] = best
        return best
    }
}
