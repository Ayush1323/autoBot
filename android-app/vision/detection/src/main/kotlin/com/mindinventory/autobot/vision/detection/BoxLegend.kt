package com.mindinventory.autobot.vision.detection

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.PixelPoint
import com.mindinventory.autobot.core.models.Player
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * In some arenas every box shows a picture, and a legend below the board tells how many points each picture
 * is worth. This reads the legend and then the points and the owner of a box.
 *
 * The points are not built in: they are read from the legend, and a box is worth as much as the entry whose
 * colors it shares. The place of the legend was measured on 1080 x 2400 captures of the disco arena, the only
 * one seen so far; its picture and numbers have to be readable, otherwise there is no legend.
 */
internal class BoxLegend private constructor(private val entries: List<Entry>) {
    private class Entry(val look: Look, val points: Int)

    /** Points of the pictures, from left to right. */
    val points: List<Int> get() = entries.map { it.points }

    /** [points] and [owner] are null if they cannot be told, for example while something covers the box. */
    class Content(val owner: Player?, val points: Int?)

    fun read(image: ArgbImage, topLeft: PixelPoint, bottomRight: PixelPoint): Content {
        val width = bottomRight.x - topLeft.x
        val height = bottomRight.y - topLeft.y
        val look = Look.of(
            image, topLeft.x + INSET * width, topLeft.y + INSET * height,
            bottomRight.x - INSET * width, bottomRight.y - INSET * height,
        )
        // The points won fly over the board as a bright tile.
        if (look.glow > MAX_GLOW) return Content(null, null)
        val owner = when {
            look.green >= OWNER_SHARE && look.crimson <= NOISE -> Player.ME
            look.crimson >= OWNER_SHARE && look.green <= NOISE -> Player.OPPONENT
            else -> null
        }
        if (look.share !in PICTURE_SHARE) return Content(owner, null)
        val nearest = entries.sortedBy { it.look.distance(look) }
        val best = nearest[0].look.distance(look)
        val clear = best <= MAX_DISTANCE && nearest[1].look.distance(look) >= best + MIN_MARGIN
        return Content(owner, if (clear) nearest[0].points else null)
    }

    /** How the colored and pale pixels of an area are divided, and how much of it is filled by an owner's color. */
    private class Look(val shares: DoubleArray, val share: Double, val green: Double, val crimson: Double, val glow: Double) {
        fun distance(other: Look): Double = shares.indices.sumOf { abs(shares[it] - other.shares[it]) }

        companion object {
            fun of(image: ArgbImage, left: Float, top: Float, right: Float, bottom: Float): Look {
                val counts = IntArray(4)
                var green = 0
                var crimson = 0
                var glow = 0
                var total = 0
                var y = top
                while (y <= bottom) {
                    var x = left
                    while (x <= right) {
                        val p = pixel(image, x, y)
                        val kind = kindOf(p)
                        if (kind >= 0) {
                            counts[kind]++
                        } else {
                            val r = p shr 16 and 255
                            val g = p shr 8 and 255
                            val b = p and 255
                            if (g >= 48 && 2 * r <= g && 2 * b <= g) green++
                            if (r >= 48 && 3 * g <= r && 8 * b in r..5 * r) crimson++
                            if (maxOf(r, g) >= GLOWING && (2 * r <= g || 2 * g <= r)) glow++
                        }
                        total++
                        x += STEP
                    }
                    y += STEP
                }
                val colored = counts.sum()
                fun share(n: Int) = if (total == 0) 0.0 else n.toDouble() / total
                return Look(
                    DoubleArray(counts.size) { counts[it].toDouble() / maxOf(1, colored) },
                    share(colored), share(green), share(crimson), share(glow),
                )
            }

            /** Orange or yellow, cyan, violet, white or grey; -1 for the colors of boxes and their owners. */
            private fun kindOf(p: Int): Int {
                val r = p shr 16 and 255
                val g = p shr 8 and 255
                val b = p and 255
                val max = maxOf(r, g, b)
                val min = minOf(r, g, b)
                return when {
                    max >= 72 && (max - min) * 4 <= max -> 3
                    max < 112 -> -1
                    r >= g && g >= b && g * 20 >= r * 7 && (r - b) * 2 >= r -> 0
                    b >= g && g > r && g * 2 >= b -> 1
                    max >= 128 && b >= r && r > g && g * 2 <= b -> 2
                    else -> -1
                }
            }
        }
    }

    internal companion object {
        private const val WIDTH = 1080f
        private const val HEIGHT = 2400f

        /** The lines between and around the four entries, and two heights at which nothing touches them. */
        private val LINES = floatArrayOf(246f, 391.5f, 540f, 687.5f, 833f)
        private val CHECKED = floatArrayOf(2300f, 2345f)
        private const val BESIDE = 9f

        /** Left part of an entry with the picture, right part with the number. */
        private const val PICTURE_TOP = 2264f
        private const val PICTURE_BOTTOM = 2343f
        private val PICTURE = 0.06f..0.54f
        private val NUMBER = 0.545f..0.93f

        private const val STEP = 2f
        private const val INSET = 0.2f
        private const val OWNER_SHARE = 0.45
        private const val NOISE = 0.1
        private const val GLOWING = 184
        private const val MAX_GLOW = 0.1

        /** A picture covers 5 to 35 % of the area looked at. */
        private val PICTURE_SHARE = 0.03..0.5

        /** Boxes of the recorded match differ from their own entry by up to 0.37 and from the others by at least 0.7. */
        private const val MAX_DISTANCE = 0.42
        private const val MIN_MARGIN = 0.25

        /** The legend on [image], or null if there is none or a part of it is not understood. */
        fun find(image: ArgbImage): BoxLegend? {
            if (!hasFrame(image)) return null
            val entries = (0 until LINES.size - 1).map { i ->
                val left = LINES[i] + 3
                val width = LINES[i + 1] - LINES[i] - 6
                val look = Look.of(
                    image, x(image, left + PICTURE.start * width), y(image, PICTURE_TOP),
                    x(image, left + PICTURE.endInclusive * width), y(image, PICTURE_BOTTOM),
                )
                val points = LegendNumber.read(
                    image, x(image, left + NUMBER.start * width).roundToInt(), y(image, PICTURE_TOP).roundToInt(),
                    x(image, left + NUMBER.endInclusive * width).roundToInt(), y(image, PICTURE_BOTTOM).roundToInt(),
                )
                Entry(look, points ?: return null)
            }
            val alike = entries.indices.any { i -> (0 until i).any { entries[i].look.distance(entries[it].look) < 2 * MIN_MARGIN } }
            return if (alike) null else BoxLegend(entries)
        }

        private fun hasFrame(image: ArgbImage): Boolean = CHECKED.all { height ->
            val y = y(image, height)
            LINES.indices.all { i ->
                fun dark(offset: Float) = pixel(image, x(image, LINES[i] + offset), y).let { maxOf(it shr 16 and 255, it shr 8 and 255, it and 255) } < 88
                pixel(image, x(image, LINES[i]), y).let { minOf(it shr 16 and 255, it shr 8 and 255, it and 255) } >= 88 &&
                    (i == 0 || dark(-BESIDE)) && (i == LINES.size - 1 || dark(BESIDE))
            }
        }

        private fun x(image: ArgbImage, x: Float) = x * image.width / WIDTH
        private fun y(image: ArgbImage, y: Float) = y * image.height / HEIGHT

        private fun pixel(image: ArgbImage, x: Float, y: Float): Int =
            image[x.roundToInt().coerceIn(0, image.width - 1), y.roundToInt().coerceIn(0, image.height - 1)]
    }
}

/** Reads a number such as "+4" (white) or "-1" (red) from the legend. Only the digits seen so far are known. */
internal object LegendNumber {
    fun read(image: ArgbImage, left: Int, top: Int, right: Int, bottom: Int): Int? {
        val glyphs = glyphs(image, left, top, right, bottom)
        if (glyphs.size !in 2..3) return null
        val sign = glyphs[0]
        // A plus is about as high as wide.
        val negative = when {
            sign.height * 2 <= sign.width -> true
            sign.height * 4 >= sign.width * 3 && sign.width * 4 >= sign.height * 3 -> false
            else -> return null
        }
        var value = 0
        for (glyph in glyphs.drop(1)) value = value * 10 + (digit(glyph) ?: return null)
        return if (negative) -value else value
    }

    /** [cells] holds how much of each cell of a [COLS] x [ROWS] grid is filled, row by row, from 0 to 9. */
    internal class Glyph(val width: Int, val height: Int, val cells: List<Int>)

    /** The shapes from left to right, separated by empty columns. [isInk] tells the color of the digits. */
    internal fun glyphs(
        image: ArgbImage, left: Int, top: Int, right: Int, bottom: Int,
        isInk: (r: Int, g: Int, b: Int) -> Boolean = { r, g, b -> r > 150 && (g > 150 && b > 150 || g < 70 && b < 70) },
    ): List<Glyph> {
        fun ink(x: Int, y: Int): Boolean {
            if (x !in 0 until image.width || y !in 0 until image.height) return false
            val p = image[x, y]
            return isInk(p shr 16 and 255, p shr 8 and 255, p and 255)
        }
        val result = ArrayList<Glyph>()
        var start = -1
        for (x in left..right + 1) {
            val filled = x <= right && (top..bottom).count { ink(x, it) } >= 2
            if (filled && start < 0) start = x
            if (!filled && start >= 0) {
                // Signs and digits are in one piece. What is above or below, with empty rows between, is a spark flying past.
                val rows = pieces((top..bottom).filter { y -> (start until x).any { ink(it, y) } })
                    .maxBy { piece -> piece.sumOf { y -> (start until x).count { ink(it, y) } } }
                val columns = (start until x).filter { c -> rows.any { ink(c, it) } }
                val from = columns.first()
                val width = columns.last() - from + 1
                val height = rows.last() - rows.first() + 1
                val cells = List(ROWS * COLS) { i ->
                    val x0 = from + i % COLS * width / COLS
                    val x1 = maxOf(x0 + 1, from + (i % COLS + 1) * width / COLS)
                    val y0 = rows.first() + i / COLS * height / ROWS
                    val y1 = maxOf(y0 + 1, rows.first() + (i / COLS + 1) * height / ROWS)
                    var n = 0
                    for (cy in y0 until y1) for (cx in x0 until x1) if (ink(cx, cy)) n++
                    (9f * n / ((x1 - x0) * (y1 - y0))).roundToInt()
                }
                if (width >= 3) result.add(Glyph(width, height, cells))
                start = -1
            }
        }
        return result
    }

    /** Splits ascending [numbers] wherever one is missing. */
    private fun pieces(numbers: List<Int>): List<List<Int>> {
        val result = ArrayList<MutableList<Int>>()
        for (n in numbers) if (result.lastOrNull()?.last() == n - 1) result.last().add(n) else result.add(mutableListOf(n))
        return result
    }

    /** The digit [glyph] looks like, or null if it is like none or like two. */
    internal fun digit(glyph: Glyph, digits: List<Pair<Int, List<Int>>> = DIGITS): Int? {
        val near = digits.map { (digit, cells) -> digit to glyph.cells.indices.sumOf { abs(glyph.cells[it] - cells[it]) } / glyph.cells.size.toDouble() }
            .sortedBy { it.second }
        return near[0].first.takeIf { near[0].second <= MAX_DIFFERENCE && near[1].second >= near[0].second + MIN_MARGIN }
    }

    private const val COLS = 5
    private const val ROWS = 7

    /** Mean difference per cell, of 9. */
    private const val MAX_DIFFERENCE = 1.8
    private const val MIN_MARGIN = 0.8

    private val DIGITS = shapes(
        1 to "59999 57999 05999 05999 05999 05999 04988",
        2 to "17982 77268 51049 00085 00680 48800 79996",
        3 to "79973 12893 18940 05794 00048 31167 69961",
        4 to "00291 01950 08601 78027 77468 56578 00057",
    )

    internal fun shapes(vararg digits: Pair<Int, String>): List<Pair<Int, List<Int>>> =
        digits.map { (digit, cells) -> digit to cells.filter { it != ' ' }.map { it.digitToInt() } }
}
