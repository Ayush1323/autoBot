package com.mindinventory.autobot.vision.classification

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.CardReader
import com.mindinventory.autobot.core.models.CardSlot
import com.mindinventory.autobot.core.models.CardState
import com.mindinventory.autobot.core.models.CardTable
import com.mindinventory.autobot.core.models.PixelPoint
import com.mindinventory.autobot.core.models.PowerCard
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Reads the row of power cards of a 300 Mind match. How colorful a card is tells its state: lit, dimmed
 * during the other player's turn, or grey once used. A lit card is recognized by the average colors of a
 * coarse grid. It rises when it becomes ready, so a few heights are compared. Positions were measured on
 * 1080 x 2400 captures; where three cards per player are allowed they stand a little further apart.
 */
class ColorCardReader : CardReader {

    override fun read(image: ArgbImage) = CardTable(OWN.map { slot(image, it) }, OPPONENT.map { slot(image, it) })

    private fun slot(image: ArgbImage, places: List<Int>): CardSlot {
        val color = signature(image, places[0]).map { max3(it) - min3(it) }.average() / 2.55
        val found = if (color <= USED_COLOR) null else recognize(image, places)
        val card = found?.first
        val center = PixelPoint((found?.second ?: places[0]) * image.width / WIDTH, CENTER_Y * image.height / HEIGHT)
        val state = when {
            card != null -> CardState.READY
            color <= USED_COLOR -> CardState.USED
            color <= WAITING_COLOR -> CardState.WAITING
            else -> CardState.OTHER
        }
        return CardSlot(state, card, center)
    }

    /** The card that fits best anywhere around its place, and where. */
    private fun recognize(image: ArgbImage, places: List<Int>): Pair<PowerCard, Int>? {
        val grids = places.flatMap { x -> RAISED.map { x to signature(image, x, it) } }
        val (best, difference) = grids.flatMap { (x, grid) ->
            SIGNATURES.map { (card, expected) -> (card to x) to difference(grid, expected) }
        }.minBy { it.second }
        if (difference <= MAX_DIFFERENCE) return best
        // Cards known only from their grey picture, by how light and dark are divided.
        return grids.firstNotNullOfOrNull { (x, grid) ->
            val light = grid.map(::light)
            SHAPES.firstOrNull { (_, shape) -> likeness(light, shape) >= MIN_LIKENESS }?.let { it.first to x }
        }
    }

    private fun light(c: Int) = 0.3 * (c shr 16) + 0.59 * (c shr 8 and 255) + 0.11 * (c and 255)

    /** 1 if both are the same apart from brightness and contrast, about 0 if unrelated. */
    private fun likeness(a: List<Double>, b: List<Double>): Double {
        val ma = a.average()
        val mb = b.average()
        val spread = sqrt(a.sumOf { (it - ma) * (it - ma) } * b.sumOf { (it - mb) * (it - mb) })
        return if (spread < 1.0) 0.0 else a.indices.sumOf { (a[it] - ma) * (b[it] - mb) } / spread
    }

    /** Average color of each cell of a [ROWS] x [COLS] grid inside the card, row by row. */
    private fun signature(image: ArgbImage, x: Int, raised: Int = 0): List<Int> = List(ROWS * COLS) { i ->
        val left = x - COLS * CELL_WIDTH / 2 + i % COLS * CELL_WIDTH
        val top = CENTER_Y - raised - ROWS * CELL_HEIGHT / 2 + i / COLS * CELL_HEIGHT
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        for (dy in 0 until CELL_HEIGHT step 2) for (dx in 0 until CELL_WIDTH step 2) {
            val px = ((left + dx) * image.width / WIDTH).toInt()
            val py = ((top + dy) * image.height / HEIGHT).toInt()
            if (px !in 0 until image.width || py !in 0 until image.height) continue
            val p = image[px, py]
            r += p shr 16 and 255
            g += p shr 8 and 255
            b += p and 255
            n++
        }
        if (n == 0) 0 else (r / n shl 16) or (g / n shl 8) or b / n
    }

    private fun difference(a: List<Int>, b: List<Int>): Double = a.indices.sumOf { i ->
        abs((a[i] shr 16) - (b[i] shr 16)) + abs((a[i] shr 8 and 255) - (b[i] shr 8 and 255)) +
            abs((a[i] and 255) - (b[i] and 255))
    } / (3.0 * a.size)

    private fun max3(c: Int) = maxOf(c shr 16, c shr 8 and 255, c and 255)
    private fun min3(c: Int) = minOf(c shr 16, c shr 8 and 255, c and 255)

    private companion object {
        const val WIDTH = 1080f
        const val HEIGHT = 2400f

        /**
         * Each place in the arenas with two cards per player, then those up to the arenas with three. There the first card
         * was measured at 103 to 105: with only 113 and 97, a soldier and a blue bull stayed unknown for two whole matches.
         */
        val OWN = listOf(listOf(113, 109, 105, 101, 97), listOf(273, 269, 265), listOf(433, 429, 425))
        val OPPONENT = listOf(listOf(647, 651), listOf(806, 810, 814), listOf(966, 970, 974, 978))
        const val CENTER_Y = 785
        const val ROWS = 5
        const val COLS = 4
        const val CELL_WIDTH = 16
        const val CELL_HEIGHT = 20

        /** Pixels a card may be higher than in [SIGNATURES]; 14 was measured in the jungle theme, 32 in Mexico. */
        val RAISED = -4..36 step 4

        /** At its best height the same card differs by up to 10 between captures, other pictures by at least 26. */
        const val MAX_DIFFERENCE = 16.0

        /** Used cards measured up to 3.2; the penguin, dimmed but not used, 8.3. */
        const val USED_COLOR = 4.5
        const val WAITING_COLOR = 26.0

        /** The same card, grey and lit, measured 0.99; different ones up to 0.76, apart from the two bulls (0.94), which differ in color. */
        const val MIN_LIKENESS = 0.96

        /** Measured on used cards, which are a little smaller than lit ones. No picture of the archer in color was taken so far. */
        val SHAPES = listOf(
            PowerCard.ARCHER to listOf(65, 75, 65, 38, 66, 67, 78, 39, 42, 51, 64, 26, 45, 62, 36, 17, 62, 49, 17, 15).map { it.toDouble() },
        )

        private fun grid(text: String) = text.split(" ").map { it.toInt(16) }

        /** Each card at rest and slightly raised, as at the start of the player's turn. */
        val SIGNATURES = listOf(
            PowerCard.PENGUIN to grid(
                "4C89D7 5A81B0 6F93BC 415B7A 363D48 CBCBC6 CDD4D2 777D74 333438 878787 " +
                    "DED5CD E2D7B8 95694A 2F3338 4C5055 636869 4F433D 35383E B89E72 ADC8C6",
            ),
            PowerCard.PHOENIX to grid(
                "A0257B E28869 E2964D 72237D C84C5E B072A2 CEA663 C16441 963893 E0917D " +
                    "F7E29F B0729D 7D22A5 E85952 D18145 6D2DA5 802D67 A33434 532743 543469",
            ),
            PowerCard.SOLDIER to grid(
                "6B0B8F 96575B 680595 603C4B 660A88 DE866A 741E8B CB9174 682C66 A2496C " +
                    "A55553 AD6F5F 5D674D 6E4F63 5E423F 68585B 4A4C38 5B5B49 5D5155 65303D",
            ),
            PowerCard.SOLDIER to grid(
                "6B1487 9E5A5A 671284 53254E 63058D C9756C 742089 9C7566 662B69 A9506B " +
                    "9E535B C57C60 565B47 6D5361 5B4443 90675E 504A3B 555745 563F51 985355",
            ),
            PowerCard.MASKED_MAN to grid(
                "4D2423 9F6F58 A67157 603521 5A1E69 937465 947666 714C3C 570D78 B47685 " +
                    "D89173 8C3E68 603C58 585047 A17151 93573D 5F472E 30635D 7B3F26 56375B",
            ),
            PowerCard.MASKED_MAN to grid(
                "5D1C35 9B614A 935840 5E2915 621674 8C685A 906B5C 844A37 59007C A15C79 " +
                    "D08065 792561 704242 515C4D A96744 815745 354C3D 12655F 743422 450D5C",
            ),
            PowerCard.ORANGE_BULL to grid(
                "8A4420 9D6C45 BC7F45 904820 A67856 834427 894629 A27757 C17F5A 604D49 " +
                    "5D4A46 BA7C5A B4663E C2865C C0835A B46C42 C87342 D8AF68 D8AE5F CB7B46",
            ),
            PowerCard.BLUE_BULL to grid(
                "778FA4 9C9BA0 9EBDC9 7F95AA 6C96A4 72879E 71879D 719CAA 9BB1C2 94565E " +
                    "955860 9DB3C1 89A1AB B3C1C2 B1BFC0 7E99A8 A0B5C3 E0D4B4 E0D4B4 9BB0C0",
            ),
            // Over 530 pictures of three matches these two differed by up to 10 from the card itself and by at least 20 from everything else.
            PowerCard.BLACK_FOX to grid(
                "454257 4D4C62 54536A 434257 807E8C 363343 434055 63616B 977AA9 827D8F " +
                    "726E80 7F728E 8F7299 8E7D97 8A7992 695B73 85645D 604940 916A64 805458",
            ),
            PowerCard.ORANGE_FOX to grid(
                "E09556 E89F59 F6B36C E6954C DFB289 B37D4B DC9E61 C99A72 8E7E97 B39B86 " +
                    "BE9F83 BC9B90 487F9F 7C939B 788D97 84827C 917660 C3824B 6F6C65 5C5C5E",
            ),
        )
    }
}
