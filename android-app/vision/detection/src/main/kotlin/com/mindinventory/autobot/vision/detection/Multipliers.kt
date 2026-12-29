package com.mindinventory.autobot.vision.detection

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.PixelPoint
import kotlin.math.roundToInt

/**
 * In some arenas a number stands above every column of boxes and left of every row. With "x1" to "x3" a box is worth its column's number
 * times its row's number, with "+1" to "+3" (Mexico) both together. Both rules were checked with recorded matches: the
 * points of the boxes of both players added up to the scores that the game showed, such as 58 - 47.
 *
 * A label that is covered or unclear gives null for its row or column, never a guess.
 */
internal class Multipliers(val cols: List<Int?>, val rows: List<Int?>, val added: Boolean = false) {

    fun pointsOf(row: Int, col: Int): Int? = rows[row]?.let { r -> cols[col]?.let { c -> if (added) r + c else r * c } }

    internal companion object {
        /** The labels stand half a box outside of the board. The window around one, in box sizes. */
        private const val AWAY = 0.5f
        private const val HALF_WIDTH = 0.25f
        private const val HALF_HEIGHT = 0.21f

        /** The x and the digit measured 0.2 and 0.3 of a box, the plus 0.13. */
        private val TIMES_HEIGHT = 0.17f..0.24f
        private val PLUS_HEIGHT = 0.11f..0.16f
        private val DIGIT_HEIGHT = 0.26f..0.34f

        /** So many of the labels must be read, or the screen has none and something else looked like one. */
        private const val MIN_SHARE = 0.6

        /** The digits of the labels are thinner than those of the legend. */
        private val DIGITS = LegendNumber.shapes(
            1 to "35899 65899 00699 00699 00699 00699 00699",
            2 to "27983 78278 54078 00592 03940 39500 99885",
            3 to "27983 88269 32068 00894 21069 88069 38884",
        )

        /** The numbers around the board with these [dots], or null if there are none. */
        fun find(image: ArgbImage, dots: List<List<PixelPoint>>): Multipliers? =
            find(image, dots, added = false) ?: find(image, dots, added = true)

        private fun find(image: ArgbImage, dots: List<List<PixelPoint>>, added: Boolean): Multipliers? {
            val rows = dots.size - 1
            val cols = dots[0].size - 1
            val pitchX = (dots[0][cols].x - dots[0][0].x) / cols
            val pitchY = (dots[rows][0].y - dots[0][0].y) / rows
            val ofCols = List(cols) { c -> label(image, dots[0][c].x + pitchX / 2, dots[0][c].y - AWAY * pitchY, pitchX, pitchY, added) }
            // Most arenas have no labels at all: do not look further.
            if (ofCols.all { it == null }) return null
            val ofRows = List(rows) { r -> label(image, dots[r][0].x - AWAY * pitchX, dots[r][0].y + pitchY / 2, pitchX, pitchY, added) }
            val read = ofCols.count { it != null } + ofRows.count { it != null }
            return if (read >= MIN_SHARE * (rows + cols)) Multipliers(ofCols, ofRows, added) else null
        }

        /** Sparks may fly past, so only a sign and a digit of the right heights beside each other count. */
        private fun label(image: ArgbImage, x: Float, y: Float, pitchX: Float, pitchY: Float, added: Boolean): Int? {
            val glyphs = glyphs(image, x, y, pitchX, pitchY, added)
            val sign = if (added) PLUS_HEIGHT else TIMES_HEIGHT
            val digits = (1 until glyphs.size).filter { i ->
                glyphs[i - 1].height / pitchY in sign && glyphs[i].height / pitchY in DIGIT_HEIGHT
            }.map { LegendNumber.digit(glyphs[it], DIGITS) }
            return digits.singleOrNull()
        }

        private fun glyphs(image: ArgbImage, x: Float, y: Float, pitchX: Float, pitchY: Float, added: Boolean) = LegendNumber.glyphs(
            image, (x - HALF_WIDTH * pitchX).roundToInt(), (y - HALF_HEIGHT * pitchY).roundToInt(),
            (x + HALF_WIDTH * pitchX).roundToInt(), (y + HALF_HEIGHT * pitchY).roundToInt(), if (added) ::isOrange else ::isGolden,
        )

        /** Golden yellow, also when the screen is dimmed. */
        private fun isGolden(r: Int, g: Int, b: Int) = r >= 96 && g * 20 in r * 11..r * 18 && b * 5 <= r * 2

        /** The numbers with a plus are 0xF88838. */
        private fun isOrange(r: Int, g: Int, b: Int) = r >= 120 && g * 20 in r * 9..r * 14 && b * 5 <= r * 2
    }
}
