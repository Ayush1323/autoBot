package com.mindinventory.autobot.vision.detection

import com.mindinventory.autobot.core.models.PixelPoint
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class Blob(val x: Float, val y: Float, val size: Float)

/** An axis-aligned grid fitted to blobs. [found] is keyed by (row, col). */
internal class Lattice(
    val rows: Int,
    val cols: Int,
    val found: Map<Pair<Int, Int>, Blob>,
    /** A sparse outer row or column with two or more blobs was discarded. */
    val trimmedSuspicious: Boolean,
) {
    val fill: Double get() = found.size.toDouble() / (rows * cols)
    val missing: Int get() = rows * cols - found.size
    val dotSize: Float get() = found.values.map { it.size }.sorted()[found.size / 2]

    /** Positions of every lattice point; absent dots are placed from their column and row medians. */
    fun points(): List<List<PixelPoint>> {
        val xs = FloatArray(cols) { c -> median(found.filterKeys { it.second == c }.values.map { it.x }) }
        val ys = FloatArray(rows) { r -> median(found.filterKeys { it.first == r }.values.map { it.y }) }
        return List(rows) { r ->
            List(cols) { c -> found[r to c]?.let { PixelPoint(it.x, it.y) } ?: PixelPoint(xs[c], ys[r]) }
        }
    }

    private fun median(values: List<Float>) = values.sorted()[values.size / 2]

    companion object {
        /** Best lattice over all groups of similarly sized blobs, or null. */
        fun fit(blobs: List<Blob>, minPerSide: Int, minFill: Double): Lattice? {
            var best: Lattice? = null
            var lastSize = 0f
            for (reference in blobs.map { it.size }.sorted()) {
                if (reference < lastSize * 1.1f) continue
                lastSize = reference
                val group = blobs.filter { it.size >= reference * 0.8f && it.size <= reference * 1.3f }
                val candidate = fitGroup(group, minPerSide) ?: continue
                if (candidate.fill < minFill) continue
                if (best == null || candidate.found.size > best.found.size) best = candidate
            }
            return best
        }

        private fun fitGroup(blobs: List<Blob>, minPerSide: Int): Lattice? {
            if (blobs.size < minPerSide * minPerSide - 1 || blobs.size > 600) return null
            val pitchX = pitch(blobs, { it.x }, { it.y }) ?: return null
            val pitchY = pitch(blobs, { it.y }, { it.x }) ?: return null

            // Flood fill over blobs that sit one pitch apart; keep the largest connected grid.
            val unvisited = blobs.indices.toMutableSet()
            var largest = emptyMap<Pair<Int, Int>, Blob>()
            while (unvisited.isNotEmpty()) {
                val start = unvisited.first().also { unvisited.remove(it) }
                val cells = HashMap<Pair<Int, Int>, Blob>()
                val queue = ArrayDeque(listOf(start to (0 to 0)))
                while (queue.isNotEmpty()) {
                    val (index, cell) = queue.removeFirst()
                    val a = blobs[index]
                    cells[cell] = a
                    val iterator = unvisited.iterator()
                    while (iterator.hasNext()) {
                        val j = iterator.next()
                        val dx = (blobs[j].x - a.x) / pitchX
                        val dy = (blobs[j].y - a.y) / pitchY
                        val stepX = dx.roundToInt()
                        val stepY = dy.roundToInt()
                        if (abs(stepX) + abs(stepY) == 1 && abs(dx - stepX) < 0.12f && abs(dy - stepY) < 0.12f) {
                            iterator.remove()
                            queue.add(j to (cell.first + stepY to cell.second + stepX))
                        }
                    }
                }
                if (cells.size > largest.size) largest = cells
            }
            return trim(largest, minPerSide)
        }

        /** Median distance to the nearest aligned neighbor along one axis. */
        private fun pitch(blobs: List<Blob>, along: (Blob) -> Float, across: (Blob) -> Float): Float? {
            val steps = blobs.mapNotNull { a ->
                blobs.mapNotNull { b ->
                    val d = along(b) - along(a)
                    if (d > a.size && abs(across(b) - across(a)) < a.size * 0.5f) d else null
                }.minOrNull()
            }.sorted()
            return if (steps.isEmpty()) null else steps[steps.size / 2]
        }

        /** Repeatedly drops the sparsest outer row or column, which removes UI blobs that happen to align. */
        private fun trim(cells: Map<Pair<Int, Int>, Blob>, minPerSide: Int): Lattice? {
            var current = cells
            var suspicious = false
            while (current.isNotEmpty()) {
                val r0 = current.keys.minOf { it.first }
                val r1 = current.keys.maxOf { it.first }
                val c0 = current.keys.minOf { it.second }
                val c1 = current.keys.maxOf { it.second }
                val rows = r1 - r0 + 1
                val cols = c1 - c0 + 1
                if (rows < minPerSide || cols < minPerSide) return null
                val sides = listOf(
                    current.keys.filter { it.first == r0 } to cols,
                    current.keys.filter { it.first == r1 } to cols,
                    current.keys.filter { it.second == c0 } to rows,
                    current.keys.filter { it.second == c1 } to rows,
                )
                val (keys, length) = sides.minBy { it.first.size.toDouble() / it.second }
                if (keys.size >= length * 0.6) {
                    val shifted = current.mapKeys { (k, _) -> k.first - r0 to k.second - c0 }
                    return Lattice(rows, cols, shifted, suspicious)
                }
                if (keys.size >= 2) suspicious = true
                current = current - keys.toSet()
            }
            return null
        }
    }
}
