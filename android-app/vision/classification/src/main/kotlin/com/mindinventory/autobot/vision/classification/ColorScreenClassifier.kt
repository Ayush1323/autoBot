package com.mindinventory.autobot.vision.classification

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.ScreenClassification
import com.mindinventory.autobot.core.models.ScreenClassifier
import com.mindinventory.autobot.core.models.ScreenState

/**
 * Recognizes the 300 Mind match and result screens from the colors of their fixed controls, so no
 * user screenshots are needed. Positions were measured on 1080 x 2400 captures.
 *
 * The turn banner is green on the player's turn and pink on the opponent's.
 *
 * Home, loading and power-up screens are reported as UNKNOWN, on which nothing is done.
 */
class ColorScreenClassifier : ScreenClassifier {

    override fun classify(image: ArgbImage): ScreenClassification {
        if (hasScoreBox(image)) {
            // The banner is also the turn timer. The player's drains from the right, so only its left end is read. The opponent's drains
            // from the left in the Las Vegas arena.
            val pink = maxOf(
                solidRows(image, 0.22f, 0.27f, 0.35f, 0.385f, ::isPink), solidRows(image, 0.22f, 0.27f, 0.63f, 0.66f, ::isPink),
            )
            val green = solidRows(image, 0.22f, 0.27f, 0.336f, 0.344f, ::isGreen)
            return when {
                green >= BANNER_ROWS && pink < BANNER_ROWS / 4 -> sure(ScreenState.PLAYER_TURN)
                pink >= BANNER_ROWS && green < BANNER_ROWS / 4 -> sure(ScreenState.OPPONENT_TURN)
                else -> sure(ScreenState.MATCH_BOARD)
            }
        }
        if (isResult(image)) return sure(ScreenState.MATCH_RESULT)
        return ScreenClassification(ScreenState.UNKNOWN, 0.0)
    }

    private fun sure(state: ScreenState) = ScreenClassification(state, 0.95)

    /** Green score on the left and pink score on the right, at the top of a match. */
    private fun hasScoreBox(image: ArgbImage): Boolean =
        share(image, 0.35f, 0.40f, 0.11f, 0.16f, ::isGreen) > 0.6 &&
            share(image, 0.62f, 0.65f, 0.11f, 0.16f, ::isPink) > 0.6

    /** The white-bordered final score panel above a yellow button. */
    private fun isResult(image: ArgbImage): Boolean =
        solidRows(image, 0.425f, 0.45f, 0.35f, 0.65f, ::isWhite) > 0 &&
            solidRows(image, 0.475f, 0.50f, 0.35f, 0.65f, ::isWhite) > 0 &&
            share(image, 0.36f, 0.64f, 0.895f, 0.945f, ::isYellow) > 0.45

    private fun share(
        image: ArgbImage, left: Float, right: Float, top: Float, bottom: Float, test: (Int, Int, Int) -> Boolean,
    ): Double {
        var hits = 0
        var total = 0
        for (y in (top * image.height).toInt() until (bottom * image.height).toInt() step 2) {
            for (x in (left * image.width).toInt() until (right * image.width).toInt() step 2) {
                val p = image[x, y]
                if (test(p shr 16 and 255, p shr 8 and 255, p and 255)) hits++
                total++
            }
        }
        return if (total == 0) 0.0 else hits.toDouble() / total
    }

    /** Fraction of the image height covered by rows that are almost entirely of one color. */
    private fun solidRows(
        image: ArgbImage, top: Float, bottom: Float, left: Float, right: Float, test: (Int, Int, Int) -> Boolean,
    ): Double {
        var rows = 0
        for (y in (top * image.height).toInt() until (bottom * image.height).toInt()) {
            var hits = 0
            var total = 0
            for (x in (left * image.width).toInt() until (right * image.width).toInt() step 3) {
                val p = image[x, y]
                if (test(p shr 16 and 255, p shr 8 and 255, p and 255)) hits++
                total++
            }
            if (hits >= total * 0.85) rows++
        }
        return rows.toDouble() / image.height
    }

    private fun isPink(r: Int, g: Int, b: Int) = r > 160 && g < 110 && b > 25 && r - g > 100
    private fun isGreen(r: Int, g: Int, b: Int) = g > 130 && g - r > 40 && g - b > 60
    private fun isWhite(r: Int, g: Int, b: Int) = r > 170 && g > 160 && b > 170
    private fun isYellow(r: Int, g: Int, b: Int) = r > 200 && g > 130 && b < 110

    private companion object {
        /** About 10 rows on a 2400 pixel screen. */
        const val BANNER_ROWS = 0.004
    }
}
