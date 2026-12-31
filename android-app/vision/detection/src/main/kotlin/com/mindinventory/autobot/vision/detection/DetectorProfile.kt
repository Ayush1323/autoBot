package com.mindinventory.autobot.vision.detection

import java.io.StringReader
import java.util.Properties

/**
 * Colors (0xRRGGBB) and thresholds used by [LatticeBoardDetector].
 *
 * The default colors are PLACEHOLDERS. They were not measured from any real game and must be
 * calibrated against real screenshots before the detector is trusted on them.
 */
data class DetectorProfile(
    val dotColors: List<Int> = listOf(0x303030),
    /** Colors of a drawn (taken) edge. */
    val lineColors: List<Int> = listOf(0x303030, 0x1E5AC8, 0xC83232),
    /** Everything that may be seen on a free edge or an empty box, including any faint guide lines. */
    val backgroundColors: List<Int> = listOf(0xFFFFFF),
    val meFillColors: List<Int> = listOf(0x96BEFF),
    val opponentFillColors: List<Int> = listOf(0xFFAAAA),
    /** Maximum RGB Euclidean distance for a pixel to count as a given color. */
    val colorTolerance: Int = 48,
    /** Fraction of samples along an edge that must be line colored to call it drawn. */
    val occupiedFraction: Double = 0.85,
    /** At most this fraction of line samples for an edge to be called free. */
    val freeFraction: Double = 0.10,
    /** At most this fraction of unexplained (neither line nor background) samples on a free edge. */
    val maxUnknownFraction: Double = 0.20,
    /** Fraction of a box center that must have an owner color. */
    val ownerFraction: Double = 0.60,
    /** Owner color fraction at or below this is ignored; between this and [ownerFraction] is ambiguous. */
    val ownerNoiseFraction: Double = 0.10,
    val minDotsPerSide: Int = 3,
    /** Minimum share of lattice positions that must show a dot. */
    val minLatticeFill: Double = 0.90,
    /** If non-zero, any other board size lowers confidence to at most 0.2. */
    val expectedDotRows: Int = 0,
    val expectedDotCols: Int = 0,
    /** Fills of completed boxes that nobody owns (for example cobwebs). */
    val blockedFillColors: List<Int> = emptyList(),
    /** The newest line blinks. These are its darker phases; they count as drawn. Matched strictly. */
    val pulsingLineColors: List<Int> = emptyList(),
    /** Colors of items standing in a box (beetle, gift). Such a box has no owner yet and is not unclear. */
    val itemColors: List<Int> = emptyList(),
    /**
     * Count an edge of unknown color as drawn when it is shaped like a line, or was drawn in the last
     * confident reading. Never makes an edge free, so it can only keep the bot from playing there.
     */
    val resolveUnclearLines: Boolean = false,
    /**
     * Measure the colors of the board's theme from each screen: any pale round dot counts, and the two
     * checkerboard colors and their dashed guides are added to [backgroundColors].
     */
    val adaptToTheme: Boolean = false,
    /** Report boxes with a wrapped gift (blue with a pink ribbon). */
    val giftBoxes: Boolean = false,
    /** Numbers of dots per side of square boards that may be shown instead of the expected size. */
    val squareBoards: List<Int> = emptyList(),
    /** Read the points and owners of boxes with a picture, if the screen has a [BoxLegend]. */
    val boxLegend: Boolean = false,
    /** Read the points of the boxes from the [Multipliers] around the board, if the screen has them. */
    val multipliers: Boolean = false,
    /** Read the dice of the Las Vegas arena, if the screen has its bar. */
    val dice: Boolean = false,
) {
    init {
        // Loose limits would let covered or unclear edges read as free with high confidence.
        require(colorTolerance in 0..120) { "colorTolerance must be 0..120" }
        require(occupiedFraction in 0.6..1.0) { "occupiedFraction must be 0.6..1.0" }
        require(freeFraction in 0.0..0.3) { "freeFraction must be 0..0.3" }
        require(maxUnknownFraction in 0.0..0.35) { "maxUnknownFraction must be 0..0.35" }
        require(ownerFraction in 0.4..1.0) { "ownerFraction must be 0.4..1.0" }
        require(ownerNoiseFraction in 0.0..0.3) { "ownerNoiseFraction must be 0..0.3" }
        require(minLatticeFill in 0.75..1.0) { "minLatticeFill must be 0.75..1.0" }
        require(expectedDotRows >= 0 && expectedDotCols >= 0) { "Expected board size cannot be negative" }
    }

    fun toPropertiesString(): String = buildString {
        fun put(k: String, v: Any) { append(k).append('=').append(v).append('\n') }
        fun colors(c: List<Int>) = c.joinToString(",") { "%06X".format(it) }
        put("dotColors", colors(dotColors))
        put("lineColors", colors(lineColors))
        put("backgroundColors", colors(backgroundColors))
        put("meFillColors", colors(meFillColors))
        put("opponentFillColors", colors(opponentFillColors))
        put("colorTolerance", colorTolerance)
        put("occupiedFraction", occupiedFraction)
        put("freeFraction", freeFraction)
        put("maxUnknownFraction", maxUnknownFraction)
        put("ownerFraction", ownerFraction)
        put("ownerNoiseFraction", ownerNoiseFraction)
        put("minDotsPerSide", minDotsPerSide)
        put("minLatticeFill", minLatticeFill)
        put("expectedDotRows", expectedDotRows)
        put("expectedDotCols", expectedDotCols)
        if (blockedFillColors.isNotEmpty()) put("blockedFillColors", colors(blockedFillColors))
        if (pulsingLineColors.isNotEmpty()) put("pulsingLineColors", colors(pulsingLineColors))
        if (resolveUnclearLines) put("resolveUnclearLines", true)
        if (adaptToTheme) put("adaptToTheme", true)
        if (giftBoxes) put("giftBoxes", true)
        if (boxLegend) put("boxLegend", true)
        if (multipliers) put("multipliers", true)
        if (dice) put("dice", true)
        if (squareBoards.isNotEmpty()) put("squareBoards", squareBoards.joinToString(","))
        if (itemColors.isNotEmpty()) put("itemColors", colors(itemColors))
    }

    companion object {
        private fun ramp(from: Int, to: Int): List<Int> = (0..12).map { step ->
            fun mix(shift: Int): Int {
                val a = from shr shift and 0xFF
                return a + ((to shr shift and 0xFF) - a) * step / 12
            }
            (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }

        /** The dark end and the upper part of a fade; the faint middle is too close to the background. */
        private fun fade(from: Int, to: Int): List<Int> = listOf(0, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18).map { step ->
            fun mix(shift: Int): Int {
                val a = from shr shift and 0xFF
                return a + ((to shr shift and 0xFF) - a) * step / 20
            }
            (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }

        /**
         * Measured from 300 Mind captures. The last two background tones are the dashed guides under a
         * spider's glow.
         */
        val THREE_HUNDRED_MIND = DetectorProfile(
            dotColors = listOf(0xFDFDFD, 0xE8C6B0),
            lineColors = listOf(0xFFFFFF, 0xE2D6F2, 0x2FC80F, 0x48DC20, 0xE91E60, 0xF4558A),
            backgroundColors = listOf(
                0x360404, 0x6E1C12, 0x8A4A40, 0x0F1E28, 0x5A4044, 0x766365,
                0x870808, 0x9C3535, // Christmas theme boxes and dashed guides
            ),
            itemColors = listOf(0x08A0D0, 0x00C0E0),
            resolveUnclearLines = true,
            adaptToTheme = true,
            giftBoxes = true,
            boxLegend = true,
            multipliers = true,
            dice = true,
            squareBoards = listOf(3, 5, 6), // the jungle match goes from 2x2 over 4x4 to 5x5 boxes
            meFillColors = listOf(0x2EF505),
            opponentFillColors = listOf(0xFF0570),
            expectedDotRows = 8,
            expectedDotCols = 6,
            blockedFillColors = listOf(0x717171, 0x474747),
            // Each stripe fades between a near black and its full color, pink or green.
            pulsingLineColors = fade(0x0F0106, 0xCB1953) + fade(0x403236, 0xFE4A82) +
                fade(0x0F0106, 0x26B505) + fade(0x403236, 0x59E939) +
                // My own newest line fades between grey-green and full green.
                ramp(0x35532E, 0x279C0E) + ramp(0x688660, 0x5ACE3E) +
                ramp(0x293726, 0x35532E) + ramp(0x667965, 0x688660),
        )

        /** Missing keys keep their defaults; malformed values throw [IllegalArgumentException]. */
        fun fromPropertiesString(text: String): DetectorProfile {
            val p = Properties().apply { load(StringReader(text)) }
            val d = DetectorProfile()
            fun colors(k: String, def: List<Int>) = p.getProperty(k)?.split(",")
                ?.map { it.trim().removePrefix("#").toInt(16) } ?: def
            fun int(k: String, def: Int) = p.getProperty(k)?.trim()?.toInt() ?: def
            fun dbl(k: String, def: Double) = p.getProperty(k)?.trim()?.toDouble() ?: def
            return DetectorProfile(
                colors("dotColors", d.dotColors),
                colors("lineColors", d.lineColors),
                colors("backgroundColors", d.backgroundColors),
                colors("meFillColors", d.meFillColors),
                colors("opponentFillColors", d.opponentFillColors),
                int("colorTolerance", d.colorTolerance),
                dbl("occupiedFraction", d.occupiedFraction),
                dbl("freeFraction", d.freeFraction),
                dbl("maxUnknownFraction", d.maxUnknownFraction),
                dbl("ownerFraction", d.ownerFraction),
                dbl("ownerNoiseFraction", d.ownerNoiseFraction),
                int("minDotsPerSide", d.minDotsPerSide),
                dbl("minLatticeFill", d.minLatticeFill),
                int("expectedDotRows", d.expectedDotRows),
                int("expectedDotCols", d.expectedDotCols),
                colors("blockedFillColors", d.blockedFillColors),
                colors("pulsingLineColors", d.pulsingLineColors),
                colors("itemColors", d.itemColors),
                p.getProperty("resolveUnclearLines")?.trim()?.toBoolean() ?: d.resolveUnclearLines,
                p.getProperty("adaptToTheme")?.trim()?.toBoolean() ?: d.adaptToTheme,
                p.getProperty("giftBoxes")?.trim()?.toBoolean() ?: d.giftBoxes,
                p.getProperty("squareBoards")?.split(",")?.map { it.trim().toInt() } ?: d.squareBoards,
                p.getProperty("boxLegend")?.trim()?.toBoolean() ?: d.boxLegend,
                p.getProperty("multipliers")?.trim()?.toBoolean() ?: d.multipliers,
                p.getProperty("dice")?.trim()?.toBoolean() ?: d.dice,
            )
        }
    }
}
