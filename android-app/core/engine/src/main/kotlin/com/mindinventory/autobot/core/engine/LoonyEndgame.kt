package com.mindinventory.autobot.core.engine

import kotlin.math.abs

/**
 * Value of an endgame made only of independent chains and loops, where the player to move must
 * open one of them. The responder either takes everything and moves again, or declines the last
 * 2 boxes of a long chain (4 of a loop) to make the opener move again.
 *
 * Results are net points for the player to move. Not thread safe.
 */
class LoonyEndgame {
    private val memo = HashMap<List<Int>, Int>()
    private val keys = LongArray(SLOTS)
    private val values = IntArray(SLOTS)

    /** Chains and loops of plain boxes, by length. */
    fun value(chains: List<Int>, loops: List<Int> = emptyList()): Int {
        require(chains.all { it >= 1 } && loops.all { it >= 4 }) { "Bad chain or loop length" }
        return solve((chains.map { part(it, if (it >= 3) 2 else NONE) } + loops.map { part(it, 4) }).sorted())
    }

    internal fun value(p: Position, structures: List<RawStructure>): Int =
        solve(structures.map { s -> part(s.boxes.sumOf { p.points[it] }, declineCost(p, s)) }.sorted())

    /** The first [n] of [parts], made by [part]. Sorts them. Much faster than the other forms when repeated. */
    internal fun value(parts: IntArray, n: Int): Int {
        if (n == 0) return 0
        for (i in 1 until n) {
            val x = parts[i]
            var j = i - 1
            while (j >= 0 && parts[j] > x) {
                parts[j + 1] = parts[j]
                j--
            }
            parts[j + 1] = x
        }
        var key = n.toLong()
        for (i in 0 until n) key = (key xor parts[i].toLong()) * -0x61c8864680b583ebL + (key ushr 29)
        val slot = (key ushr 40).toInt() and (SLOTS - 1)
        if (keys[slot] == key) return values[slot]
        val value = solve(List(n) { parts[it] })
        keys[slot] = key
        values[slot] = value
        return value
    }

    /** Points left behind when the responder declines, or [NONE] if that is not possible. */
    private fun declineCost(p: Position, s: RawStructure): Int {
        val w = IntArray(s.boxes.size) { p.points[s.boxes[it]] }
        val n = w.size
        if (s.kind == StructureKind.CHAIN) {
            // The opener chooses the end at which the last two boxes remain.
            return if (n < 3) NONE else maxOf(w[0] + w[1], w[n - 1] + w[n - 2])
        }
        val windows = IntArray(n) { w[it] + w[(it + 1) % n] + w[(it + 2) % n] + w[(it + 3) % n] }
        // Opening between boxes i - 1 and i rules out the windows that contain both; the responder has the rest.
        return (0 until n).maxOf { i -> (0 until n).filter { (i - it + n) % n !in 1..3 }.minOf { windows[it] } }
    }

    private fun solve(parts: List<Int>): Int {
        if (parts.isEmpty()) return 0
        memo[parts]?.let { return it }
        var best = Int.MIN_VALUE
        for (i in parts.indices) {
            if (i > 0 && parts[i] == parts[i - 1]) continue
            val rest = solve(parts.subList(0, i) + parts.subList(i + 1, parts.size))
            val total = total(parts[i])
            val cost = cost(parts[i])
            val reply = if (cost == NONE) total + rest else total - cost + abs(cost + rest)
            best = maxOf(best, -reply)
        }
        memo[parts] = best
        return best
    }

    internal companion object {
        private const val COST_BITS = 9

        /** Added to both numbers of a part, which can be negative when some boxes cost points. */
        private const val SHIFT = 200

        /** The cost of a part that cannot be declined. */
        const val NONE = -SHIFT
        private const val SLOTS = 1 shl 14

        /** A chain or loop worth [total] points of which [cost] stay behind when it is declined. */
        fun part(total: Int, cost: Int) = (total + SHIFT shl COST_BITS) or cost + SHIFT

        fun total(part: Int) = (part shr COST_BITS) - SHIFT

        fun cost(part: Int) = (part and (1 shl COST_BITS) - 1) - SHIFT
    }
}
