package com.mindinventory.autobot.vision.detection

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.Dice
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.PixelPoint
import com.mindinventory.autobot.core.models.Player
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The bar below the board of the Las Vegas arena: a picture of the line that the player may draw on the left, the dice in the middle.
 * Positions and colors were measured on 1080 x 2400 captures of one match; in all of them they were the same to the pixel.
 *
 * [shown] is the kind of line in the picture, null while the dice roll and in the other player's turn.
 */
internal class DiceBar(private val number: Int?, private val shown: Orientation?) {

    /** The number, if dice and picture agree and a line of that kind is [free]. Otherwise the turn passes and nothing can be drawn. */
    fun roll(free: Collection<Orientation>): Int? = number?.takeIf { Dice.allowed(it) == shown && shown in free }

    internal companion object {
        private const val WIDTH = 1080f
        private const val HEIGHT = 2400f

        /** Two places on the golden tab "Auto roll", bright while the dice roll and dimmed otherwise. */
        private val TAB = listOf(640 to 2275, 700 to 2272)
        private val TAB_COLORS = listOf(0x7B6518, 0xFBCD35)

        /** Just above the tab, where a backdrop in the color of the dimmed tab would go on. */
        private val ABOVE_TAB = listOf(640 to 2230, 700 to 2230)

        private const val PICTURE_X = 157
        private const val PICTURE_Y = 2323

        /** From the middle of the picture to the dots at the ends of its line. */
        private const val PICTURE_REACH = 41
        private const val DICE_X = 540
        private const val DICE_Y = 2306
        private const val DICE_HALF = 26

        /** The bar if the screen has one. */
        fun find(image: ArgbImage): DiceBar? {
            fun at(x: Int, y: Int) = image[
                (x * image.width / WIDTH).roundToInt().coerceIn(0, image.width - 1),
                (y * image.height / HEIGHT).roundToInt().coerceIn(0, image.height - 1),
            ]
            if (TAB.any { (x, y) -> TAB_COLORS.none { near(at(x, y), it, 60) } }) return null
            if (ABOVE_TAB.any { (x, y) -> TAB_COLORS.any { near(at(x, y), it, 110) } }) return null
            fun dot(x: Int, y: Int) = at(x, y).let { minOf(it shr 16 and 255, it shr 8 and 255, it and 255) >= 225 }
            val middle = at(PICTURE_X, PICTURE_Y)
            val green = (middle shr 8 and 255) >= 120 && (middle shr 8 and 255) - (middle shr 16 and 255) >= 60
            val level = dot(PICTURE_X - PICTURE_REACH, PICTURE_Y) && dot(PICTURE_X + PICTURE_REACH, PICTURE_Y)
            val upright = dot(PICTURE_X, PICTURE_Y - PICTURE_REACH) && dot(PICTURE_X, PICTURE_Y + PICTURE_REACH)
            if (!green || level == upright) return DiceBar(null, null)
            val number = Pips.count(DICE_HALF * 2 + 1) { x, y -> brightness(at(DICE_X - DICE_HALF + x, DICE_Y - DICE_HALF + y)) }
            return DiceBar(number, if (upright) Orientation.VERTICAL else Orientation.HORIZONTAL)
        }

        private fun near(a: Int, b: Int, most: Int) =
            abs((a shr 16 and 255) - (b shr 16 and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255)) <= most
    }
}

private fun brightness(c: Int) = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255)

/** Dots on the face of a dice. */
internal object Pips {
    /** The share of the window that a dot covers. The single dot of a one is much larger than the others. */
    private const val LEAST = 0.012
    private const val MOST = 0.16

    /** How many dark round spots the square window of [size] pixels has, or null if that is no number of a dice. */
    fun count(size: Int, brightness: (Int, Int) -> Int): Int? {
        val light = IntArray(size * size) { brightness(it % size, it / size) }
        // At most a third of the face is covered by dots.
        val face = light.sorted()[light.size * 3 / 5]
        if (face < 90) return null
        val dark = BooleanArray(light.size) { light[it] < face * 0.62 }
        val stack = IntArray(light.size)
        var dots = 0
        for (start in dark.indices) {
            if (!dark[start]) continue
            var n = 0
            var area = 0
            var left = size
            var right = 0
            var top = size
            var bottom = 0
            stack[n++] = start
            dark[start] = false
            while (n > 0) {
                val i = stack[--n]
                val x = i % size
                val y = i / size
                area++
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
                if (x > 0 && dark[i - 1]) { dark[i - 1] = false; stack[n++] = i - 1 }
                if (x < size - 1 && dark[i + 1]) { dark[i + 1] = false; stack[n++] = i + 1 }
                if (y > 0 && dark[i - size]) { dark[i - size] = false; stack[n++] = i - size }
                if (y < size - 1 && dark[i + size]) { dark[i + size] = false; stack[n++] = i + size }
            }
            val share = area.toDouble() / light.size
            if (share < LEAST / 4) continue
            val wide = right - left + 1
            val high = bottom - top + 1
            // Something else lies over the face.
            if (share !in LEAST..MOST || wide * 3 > high * 5 || high * 3 > wide * 5) return null
            dots++
        }
        return dots.takeIf { it in Dice.NUMBERS }
    }
}

/**
 * A closed box of the Las Vegas arena shows the number for which it was closed, on green or pink. Under a turtle's shield
 * ([shielded]) the colors are pale and the dots faint, and now and then lightning runs over them.
 */
internal class DiceBox(val owner: Player?, val points: Int?, val shielded: Boolean = false) {
    internal companion object {
        /** The bright part of the face reaches 0.28 of a box from its middle. */
        private const val HALF = 0.26f

        fun read(image: ArgbImage, topLeft: PixelPoint, bottomRight: PixelPoint): DiceBox {
            val half = (HALF * (bottomRight.x - topLeft.x)).roundToInt()
            val x0 = ((topLeft.x + bottomRight.x) / 2).roundToInt() - half
            val y0 = ((topLeft.y + bottomRight.y) / 2).roundToInt() - half
            val size = 2 * half + 1
            fun at(x: Int, y: Int) = image[(x0 + x).coerceIn(0, image.width - 1), (y0 + y).coerceIn(0, image.height - 1)]
            var green = 0
            var pink = 0
            var paleGreen = 0
            var palePink = 0
            for (y in 0 until size step 2) for (x in 0 until size step 2) {
                val c = at(x, y)
                val (r, g, b) = Triple(c shr 16 and 255, c shr 8 and 255, c and 255)
                if (g >= 90 && g >= 2 * r && g >= 3 * b) green++
                if (r >= 90 && r >= 6 * g && r >= 2 * b && b >= r / 4) pink++
                if (r in 40..175 && g >= 165 && b in 85..185 && g - r >= 60 && g - b >= 50) paleGreen++
                if (r >= 145 && b in 135..215 && g in 45..160 && r - g >= 45 && b - g >= 35) palePink++
            }
            val total = ((size + 1) / 2) * ((size + 1) / 2)
            // Up to six dots cover a third of the face.
            fun covers(color: Int, other: Int) = color >= total * 0.55 && other == 0
            return when {
                covers(green, pink) -> DiceBox(Player.ME, Pips.count(size) { x, y -> brightness(at(x, y)) })
                covers(pink, green) -> DiceBox(Player.OPPONENT, Pips.count(size) { x, y -> brightness(at(x, y)) })
                covers(paleGreen, palePink) -> DiceBox(Player.ME, faint(size, 8, ::at), true)
                covers(palePink, paleGreen) -> DiceBox(Player.OPPONENT, faint(size, 16, ::at), true)
                else -> DiceBox(null, null)
            }
        }

        /**
         * The dots under a shield are only a fifth darker, but the color of the owner, at [shift], is a third weaker there. The face gets
         * darker from top to bottom, so each row is measured by itself.
         */
        private fun faint(size: Int, shift: Int, at: (Int, Int) -> Int): Int? {
            val light = Array(size) { y ->
                val row = IntArray(size) { x -> at(x, y).let { if (brightness(it) >= LIGHTNING) 255 else it shr shift and 255 } }
                val face = row.sorted()[size * 3 / 4].coerceAtLeast(1)
                IntArray(size) { x -> if (row[x] < face * FAINT) 0 else 255 }
            }
            return Pips.count(size) { x, y -> light[y][x] }
        }

        private const val FAINT = 0.78
        private const val LIGHTNING = 232
    }
}
