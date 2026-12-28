package com.mindinventory.autobot.core.engine

internal const val EXACT: Byte = 1
internal const val LOWER: Byte = 2
internal const val UPPER: Byte = 3

/** Depth recorded for subtrees searched without any heuristic evaluation. */
internal const val SOLVED = Int.MAX_VALUE

/**
 * Fixed-size, always-replace table. The hash only selects the slot; the full edge bitset is
 * stored and compared, so two different positions can never be confused.
 */
internal class TranspositionTable(sizeBits: Int, private val words: Int) {
    private val mask = (1 shl sizeBits) - 1
    private val keys = LongArray((mask + 1) * words)
    val flags = ByteArray(mask + 1)
    val depths = IntArray(mask + 1)
    val scores = IntArray(mask + 1)
    val moves = IntArray(mask + 1)

    private fun slot(hash: Long): Int = (hash ushr 32).toInt() and mask

    /** Returns the slot holding this exact position, or -1. */
    fun find(p: Position): Int {
        val s = slot(p.hash)
        if (flags[s] == 0.toByte()) return -1
        for (w in 0 until words) if (keys[s * words + w] != p.bits[w]) return -1
        return s
    }

    fun store(p: Position, depth: Int, score: Int, flag: Byte, move: Int) {
        val s = slot(p.hash)
        p.bits.copyInto(keys, s * words)
        flags[s] = flag
        depths[s] = depth
        scores[s] = score
        moves[s] = move
    }
}
