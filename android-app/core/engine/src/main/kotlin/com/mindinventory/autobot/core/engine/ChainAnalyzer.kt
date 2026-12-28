package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge

enum class StructureKind { CHAIN, LOOP }

/**
 * A maximal run of two-sided boxes connected through undrawn edges, in path order.
 * [opened] means an end of the chain touches a box that can be captured now.
 */
data class Structure(val kind: StructureKind, val boxes: List<BoxId>, val opened: Boolean = false) {
    val length: Int get() = boxes.size

    /** A chain of 3 or more boxes, or any loop: the holder of such a structure can keep control. */
    val isLong: Boolean get() = kind == StructureKind.LOOP || length >= 3
}

data class ChainAnalysis(
    val structures: List<Structure>,
    /** Boxes with exactly three drawn sides. */
    val capturable: List<BoxId>,
    /** Undrawn edges that neither complete a box nor give the opponent one. */
    val safeMoves: List<Edge>,
) {
    val longChainCount: Int get() = structures.count { it.kind == StructureKind.CHAIN && it.length >= 3 }
    val loopCount: Int get() = structures.count { it.kind == StructureKind.LOOP }
}

/** Static chain and loop analysis. It describes the position; it does not search it. */
class ChainAnalyzer {
    fun analyze(state: BoardState): ChainAnalysis {
        val p = Position(state)
        val cols = state.geometry.boxCols
        fun id(b: Int) = BoxId(b / cols, b % cols)
        return ChainAnalysis(
            structures = structuresOf(p).map { s -> Structure(s.kind, s.boxes.map(::id), s.opened) },
            capturable = (0 until p.boxCount).filter { p.sides[it] == 3 }.map(::id),
            safeMoves = (0 until p.edgeCount).filter { !p.isDrawn(it) && p.isSafe(it) }.map(state.geometry::edgeAt),
        )
    }

    /** Number of points the opponent could collect immediately (greedily) after [move]. */
    fun boxesConceded(state: BoardState, move: Edge): Int {
        val p = Position(state)
        val e = state.geometry.indexOf(move)
        require(!p.isDrawn(e)) { "Illegal move $move" }
        if (p.draw(e) != Position.NONE) return 0
        return p.greedyCapture(IntArray(p.edgeCount + 1))
    }

    /**
     * Berlekamp's long chain rule: the player who moved first prefers (dots + long chains) even.
     * This is a strategic guideline, not a proof about the result.
     */
    fun longChainRuleFavoursFirstPlayer(state: BoardState, longChains: Int): Boolean =
        (state.geometry.dotRows * state.geometry.dotCols + longChains) % 2 == 0
}

internal class RawStructure(val kind: StructureKind, val boxes: List<Int>, val opened: Boolean)

/** An edge that opens [s]. The middle one of a pair, so that the opponent cannot decline it. */
internal fun openingOf(p: Position, s: RawStructure): Int {
    val open = p.edgesOf(s.boxes[0]).filter { !p.isDrawn(it) }
    if (s.boxes.size < 2) return open[0]
    val middle = open.first { p.across(it, s.boxes[0]) == s.boxes[1] }
    if (s.boxes.size == 2 || s.kind == StructureKind.LOOP) return middle
    // The end next to the dearer pair, away from it: that pair is what declining would cost.
    fun points(i: Int, j: Int) = p.points[s.boxes[i]] + p.points[s.boxes[j]]
    val last = s.boxes.size - 1
    val atStart = points(last, last - 1) >= points(0, 1)
    val box = if (atStart) s.boxes[0] else s.boxes[last]
    val inner = if (atStart) s.boxes[1] else s.boxes[last - 1]
    return p.edgesOf(box).filter { !p.isDrawn(it) }.first { p.across(it, box) != inner }
}

internal fun structuresOf(p: Position): List<RawStructure> {
    val seen = BooleanArray(p.boxCount)
    val result = ArrayList<RawStructure>()

    fun neighbours(b: Int): List<Int> = p.edgesOf(b).filter { !p.isDrawn(it) }.map { p.across(it, b) }

    for (start in 0 until p.boxCount) {
        if (seen[start] || p.sides[start] != 2) continue
        seen[start] = true
        var opened = false
        var loop = false
        val arms = Array(2) { ArrayList<Int>() }
        val first = neighbours(start)
        for (arm in 0..1) {
            if (loop) break
            var previous = start
            var current = first[arm]
            // Both edges of `start` can't lead to the same neighbour: two boxes share one edge.
            while (current >= 0 && p.sides[current] == 2 && !seen[current]) {
                seen[current] = true
                arms[arm].add(current)
                val next = neighbours(current).first { it != previous }
                previous = current
                current = next
            }
            if (current == start) loop = true
            if (current >= 0 && p.sides[current] == 3) opened = true
        }
        val boxes = arms[0].asReversed() + start + arms[1]
        result.add(RawStructure(if (loop) StructureKind.LOOP else StructureKind.CHAIN, boxes, opened))
    }
    return result
}
