package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import java.util.Random

/**
 * Mutable bitset view of the drawn edges. Ownership is deliberately ignored: the value of the
 * remaining game depends only on which edges are drawn and what each box is worth.
 *
 * With [simple], boxes that cost points are played like all others: open boxes are always taken. Only the count is right.
 */
internal class Position(state: BoardState, simple: Boolean = false) {
    val geometry: BoardGeometry = state.geometry
    val edgeCount = geometry.edgeCount
    val boxCount = geometry.boxCount
    val words = (edgeCount + 63) / 64
    val bits = LongArray(words)

    private val boxEdges: Array<IntArray>
    private val edgeBoxes: Array<IntArray>
    private val zobrist: LongArray

    /** Points for each box. */
    val points = IntArray(boxCount) { state.pointsOf(geometry.boxAt(it)) }

    /** Some boxes cost points. Then it can be right to leave a box that could be taken. */
    val mixed = !simple && points.any { it < 0 }

    /** Number of drawn sides of each box. */
    val sides = IntArray(boxCount)

    /** sideCounts[n] = number of boxes with n drawn sides. */
    val sideCounts = IntArray(5)
    var remaining = edgeCount
        private set
    var hash = 0L
        private set

    init {
        val boxes = geometry.allBoxes()
        boxEdges = Array(boxCount) { b -> geometry.edgesOf(boxes[b]).map { geometry.indexOf(it) }.toIntArray() }
        edgeBoxes = Array(edgeCount) { e ->
            geometry.boxesOf(geometry.edgeAt(e)).map { it.row * geometry.boxCols + it.col }.toIntArray()
        }
        val random = Random(0x5EEDL)
        zobrist = LongArray(edgeCount) { random.nextLong() }
        sideCounts[0] = boxCount
        for (edge in state.occupied) if (edge in geometry) draw(geometry.indexOf(edge))
    }

    /** Takes over the lines and points of [other], a position on the same board. */
    fun copyFrom(other: Position) {
        System.arraycopy(other.bits, 0, bits, 0, words)
        System.arraycopy(other.points, 0, points, 0, boxCount)
        System.arraycopy(other.sides, 0, sides, 0, boxCount)
        System.arraycopy(other.sideCounts, 0, sideCounts, 0, sideCounts.size)
        remaining = other.remaining
        hash = other.hash
    }

    fun isDrawn(e: Int): Boolean = bits[e shr 6] and (1L shl e) != 0L

    fun boxesOf(e: Int): IntArray = edgeBoxes[e]

    fun edgesOf(box: Int): IntArray = boxEdges[box]

    /** Draws an undrawn edge and returns the points of the boxes it completed, or [NONE]. */
    fun draw(e: Int): Int {
        bits[e shr 6] = bits[e shr 6] or (1L shl e)
        hash = hash xor zobrist[e]
        remaining--
        var completed = NONE
        for (b in edgeBoxes[e]) {
            sideCounts[sides[b]]--
            sides[b]++
            sideCounts[sides[b]]++
            if (sides[b] == 4) completed = points[b] + if (completed == NONE) 0 else completed
        }
        return completed
    }

    fun undo(e: Int) {
        bits[e shr 6] = bits[e shr 6] and (1L shl e).inv()
        hash = hash xor zobrist[e]
        remaining++
        for (b in edgeBoxes[e]) {
            sideCounts[sides[b]]--
            sides[b]--
            sideCounts[sides[b]]++
        }
    }

    /** The box on the other side of [e] from [box], or -1 at the board boundary. */
    fun across(e: Int, box: Int): Int {
        val boxes = edgeBoxes[e]
        if (boxes.size < 2) return -1
        return if (boxes[0] == box) boxes[1] else boxes[0]
    }

    fun openEdgeOf(box: Int): Int = boxEdges[box].first { !isDrawn(it) }

    /**
     * An edge that completes a box and cannot usefully be declined, because it borders no
     * other box or completes both of its boxes, and does not cost points. Returns -1 if there is none.
     */
    fun forcedCapture(): Int {
        if (sideCounts[3] == 0) return -1
        for (b in 0 until boxCount) {
            if (sides[b] != 3) continue
            val e = openEdgeOf(b)
            val other = across(e, b)
            if (other < 0) {
                if (!mixed || points[b] >= 0) return e
            } else if (sides[other] == 3 && (!mixed || points[b] + points[other] >= 0)) return e
        }
        return -1
    }

    /**
     * The moves worth considering while a box can be taken, or null if none can. Taking a box and then
     * making any other move is never worse than making that move at once, because the opponent could take
     * the box and be in the same position. The one exception is leaving the last two boxes of a chain
     * (four of a loop) so that the opponent has to open the next one.
     */
    fun captureMoves(): IntArray? {
        if (sideCounts[3] == 0) return null
        val forced = forcedCapture()
        if (forced >= 0) return intArrayOf(forced)
        if (mixed) return worthwhileCaptures()
        val takes = IntArray(sideCounts[3])
        var n = 0
        var decline = -1
        var closedByOther = false
        for (b in 0 until boxCount) {
            if (sides[b] != 3) continue
            val take = openEdgeOf(b)
            val second = across(take, b)
            if (sides[second] < 2) return intArrayOf(take)
            takes[n++] = take
            val leave = otherOpenEdge(second, take)
            val third = across(leave, second)
            if (third < 0 || sides[third] < 2) {
                decline = leave
            } else if (sides[third] == 2) {
                val fourth = across(otherOpenEdge(third, leave), third)
                if (fourth >= 0 && sides[fourth] == 3) {
                    decline = leave
                    closedByOther = true
                }
            }
        }
        // With several open chains, all but one are taken first.
        val single = n == 1 || (n == 2 && closedByOther)
        if (!single) return takes.copyOf(n)
        return if (decline >= 0) intArrayOf(takes[0], decline) else intArrayOf(takes[0])
    }

    /**
     * [captureMoves] when some boxes cost points. Taking the first boxes of an open chain and then making another
     * move is never worse than making that move at once if those boxes do not cost points together, for the
     * same reason. The exceptions are the lines of these boxes and the next one: they are gone, or complete a box,
     * afterwards. Null if no open box is worth taking, so that any move may be right.
     */
    private fun worthwhileCaptures(): IntArray? {
        var moves = IntArray(0)
        for (b in 0 until boxCount) {
            if (sides[b] != 3) continue
            var box = b
            var e = openEdgeOf(b)
            var sum = 0
            val lines = ArrayList<Int>()
            while (true) {
                lines.add(e)
                sum += points[box]
                val next = across(e, box)
                if (next >= 0 && sides[next] == 3) sum += points[next]
                if (sum >= 0) {
                    if (next >= 0 && sides[next] == 2) lines.add(otherOpenEdge(next, e))
                    moves += lines.filter { it !in moves }
                    break
                }
                if (next < 0 || sides[next] != 2) break
                e = otherOpenEdge(next, e)
                box = next
            }
        }
        return if (moves.isEmpty()) null else moves
    }

    /**
     * Every move that may be right when [captureMoves] knows none. An open box that costs points and has no open
     * neighbor can wait until nothing else is left.
     */
    fun otherMoves(): IntArray {
        val moves = IntArray(remaining)
        var n = 0
        var last = -1
        for (e in 0 until edgeCount) {
            if (isDrawn(e)) continue
            var completes = 0
            for (b in edgeBoxes[e]) if (sides[b] == 3) completes++
            if (completes == edgeBoxes[e].size) last = e else moves[n++] = e
        }
        return if (n == 0) intArrayOf(last) else moves.copyOf(n)
    }

    fun otherOpenEdge(box: Int, not: Int): Int = boxEdges[box].first { it != not && !isDrawn(it) }

    /**
     * True if drawing [e] completes no box and opens none that would be worth taking. The last two arguments replace
     * the state of this position.
     */
    fun isHarmless(e: Int, sides: IntArray = this.sides, drawn: LongArray = bits): Boolean {
        for (b in edgeBoxes[e]) {
            if (sides[b] == 3) return false
            if (sides[b] == 2 && worth(b, e, sides, drawn) > 0) return false
        }
        return true
    }

    /**
     * Whether points can be won by taking [box] and the boxes behind it in order, if its open edge [from] were drawn or -1:
     * the sum at which it first becomes positive, otherwise 0 or less.
     */
    fun worth(box: Int, from: Int, sides: IntArray, drawn: LongArray): Int {
        var sum = 0
        var b = box
        var last = from
        while (true) {
            sum += points[b]
            if (sum > 0) return sum
            var e = -1
            for (x in boxEdges[b]) if (x != last && drawn[x shr 6] and (1L shl x) == 0L) e = x
            if (e < 0 || e == from) return sum
            val next = across(e, b)
            if (next < 0 || sides[next] < 2) return sum
            if (sides[next] == 3) return sum + points[next]
            last = e
            b = next
        }
    }

    /** True if drawing [e] neither completes a box nor leaves one with three sides. */
    fun isSafe(e: Int): Boolean {
        for (b in edgeBoxes[e]) if (sides[b] >= 2) return false
        return true
    }

    /** Points the side to move collects right now by capturing greedily. [taken] receives the edges, its last element the count. */
    fun greedyCapture(taken: IntArray): Int {
        var boxes = 0
        var n = 0
        while (sideCounts[3] > 0) {
            var b = 0
            while (sides[b] != 3) b++
            val e = openEdgeOf(b)
            boxes += draw(e)
            taken[n++] = e
        }
        taken[taken.size - 1] = n
        return boxes
    }

    companion object {
        /** Result of [draw] when no box was completed. */
        const val NONE = Int.MIN_VALUE
    }
}
