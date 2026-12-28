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
