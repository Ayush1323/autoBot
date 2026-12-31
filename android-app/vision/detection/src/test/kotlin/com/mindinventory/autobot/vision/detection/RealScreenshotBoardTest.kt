package com.mindinventory.autobot.vision.detection

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.SpecialType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.awt.Color
import java.awt.Rectangle
import java.io.File
import javax.imageio.ImageIO

class RealScreenshotBoardTest {
    private fun read(
        name: String,
        profile: DetectorProfile = DetectorProfile.THREE_HUNDRED_MIND,
        covered: Rectangle? = null,
    ): BoardObservation {
        val i = ImageIO.read(File("../classification/src/test/resources/fixtures/$name"))
        if (covered != null) i.createGraphics().apply { color = Color.GREEN }.fill(covered)
        val image = ArgbImage(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width))
        return LatticeBoardDetector(profile).detect(image)!!
    }

    @Test fun calmBoardIsReadConfidently() {
        val board = read("MATCH_BOARD/empty-board.png")
        assertEquals(0, board.occupied.size)
        assertTrue("${board.confidence}", board.confidence >= 0.85)
    }

    @Test fun animatingBoardsAreRefused() {
        for (name in listOf("mid", "late")) {
            val board = read("OPPONENT_TURN/$name.png")
            assertTrue("$name ${board.confidence}", board.confidence < 0.85)
        }
    }

    /** The newest line blinks. Every phase of it must count as drawn, or the board seems to change. */
    @Test fun blinkingLineIsAlwaysDrawn() {
        val line = Edge(Orientation.HORIZONTAL, 5, 0)
        for (name in listOf("your-turn-black", "blink-pink", "blink-dim")) {
            val board = read("../phone/$name.png")
            println("$name lines=${board.occupied.size} confidence=${board.confidence}")
            assertTrue(name, line in board.occupied)
            assertTrue("$name ${board.confidence}", board.confidence >= 0.85)
        }
        val early = read("OPPONENT_TURN/early.png")
        assertEquals(26, early.occupied.size)
        assertTrue("${early.confidence}", early.confidence >= 0.85)
    }

    @Test fun christmasThemeIsReadConfidently() {
        val board = read("../phone/christmas-your-turn.png")
        println("christmas lines=${board.occupied.size} confidence=${board.confidence}")
        assertTrue("${board.confidence}", board.confidence >= 0.85)
    }

    @Test fun giftsAreFoundOnlyInBoxesNotYetWon() {
        fun gifts(name: String) = read("../phone/$name.jpg").specials.map { it.type to (it.box!!.row to it.box!!.col) }.toSet()
        fun expected(vararg boxes: Pair<Int, Int>) = boxes.map { SpecialType.GIFT to it }.toSet()
        // Box (1,3) is just being closed by the opponent.
        assertEquals(expected(2 to 0, 3 to 2), gifts("gifts-soldier-used"))
        assertEquals(expected(2 to 0, 3 to 2), gifts("gifts-soldier-ready"))
        assertEquals(expected(1 to 3, 2 to 0, 3 to 2, 6 to 1), gifts("soldier-before"))
        // Beetles and a spider are blue as well.
        assertEquals(expected(), gifts("beetles"))
        assertEquals(expected(), gifts("mask-ready"))
    }

    /**
     * The disco arena: every box has a picture worth 4, 3, 2 or -1 points, as its legend says. The points of the
     * boxes each player owns have to add up to the score that the game shows in the same picture.
     */
    @Test fun boxesWithPicturesAreReadWithTheirPoints() {
        val points = listOf(
            listOf(2, 3, -1, 2, -1), listOf(-1, 4, -1, 3, -1), listOf(2, 3, 2, 4, 2), listOf(-1, 2, 3, 2, 3),
            listOf(-1, 3, 2, 4, -1), listOf(3, -1, 4, -1, 4), listOf(4, 2, -1, 2, 3),
        )
        fun score(name: String): Pair<Int, Int> {
            val board = read("../phone/$name")
            assertTrue("$name ${board.confidence}", board.confidence >= 0.85)
            for (box in board.geometry.allBoxes()) assertEquals("$name $box", points[box.row][box.col], board.values[box])
            assertEquals(emptyList<Any>(), board.specials)
            fun of(player: Player) = board.owners.filterValues { it == player }.keys.sumOf { board.values.getValue(it) }
            return of(Player.ME) to of(Player.OPPONENT)
        }
        assertEquals(37 to 9, score("disco-your-turn.png"))
        assertEquals(24 to 8, score("disco-after-bull.jpg"))
        assertEquals(4 to 2, score("disco-dimmed.jpg"))
    }

    /**
     * The arena above 1600 trophies: a box is worth the number above its column times the number beside its row. Added up over
     * the boxes of each player, that has to be the score that the game shows in the same picture. A shield tints boxes purple; in
     * these matches it was the opponent's, and only with those boxes is the score right.
     */
    @Test fun multipliersGiveTheScoreTheGameShows() {
        fun score(name: String, cols: List<Int>, rows: List<Int>, shielded: Int): Pair<Int, Int> {
            val board = read("../phone/$name.jpg")
            assertTrue("$name ${board.confidence}", board.confidence >= 0.85)
            for (box in board.geometry.allBoxes()) assertEquals("$name $box", rows[box.row] * cols[box.col], board.values[box])
            assertEquals(name, shielded, board.shielded.size)
            assertTrue(name, board.shielded.all { board.owners[it] == Player.OPPONENT })
            fun of(player: Player) = board.owners.filterValues { it == player }.keys.sumOf { board.values.getValue(it) }
            return of(Player.ME) to of(Player.OPPONENT)
        }
        assertEquals(58 to 47, score("multipliers-shields", listOf(3, 1, 2, 1, 2), listOf(1, 3, 2, 2, 3, 1, 1), 4))
        val cols = listOf(3, 2, 1, 1, 2)
        val rows = listOf(2, 1, 3, 3, 1, 2, 1)
        assertEquals(39 to 15, score("multipliers-my-turn", cols, rows, 0))
        assertEquals(47 to 41, score("multipliers-all-shielded", cols, rows, 11))
    }

    /** A flying tile and sparks are close to some labels. One that is half covered gives no points for its row. */
    @Test fun aCoveredMultiplierIsNotGuessed() {
        val rows = listOf(2, 1, 3, 3, 1, 2, 1)
        val cols = listOf(3, 2, 1, 1, 2)
        fun values(covered: Rectangle?): Map<BoxId, Int> {
            val values = read("../phone/multipliers-covered.jpg", covered = covered).values
            for ((box, points) in values) assertEquals("$box", rows[box.row] * cols[box.col], points)
            return values
        }
        assertEquals(35, values(null).size)
        // Row 3 has its label at x 65 to 115, y 1561 to 1609.
        for (cover in listOf(Rectangle(100, 1540, 40, 90), Rectangle(40, 1540, 50, 90), Rectangle(40, 1590, 100, 40))) {
            val left = values(cover)
            assertEquals("$cover", (0..6).toSet() - 3, left.keys.map { it.row }.toSet())
            assertEquals(30, left.size)
        }
    }

    /** The Mexico arena: a box is worth the number of its column plus that of its row, and some have a skull. */
    @Test fun sumsAndSkullsAreRead() {
        fun check(name: String, cols: List<Int>, rows: List<Int>, skulls: Set<Pair<Int, Int>>, shielded: Int) {
            val board = read("../phone/$name.jpg")
            assertTrue("$name ${board.confidence}", board.confidence >= 0.85)
            // A row or column whose label is covered by a spark has no points.
            for ((box, points) in board.values) assertEquals("$name $box", rows[box.row] + cols[box.col], points)
            assertTrue("$name ${board.values.size}", board.values.size >= 28)
            assertEquals(name, skulls, board.specials.map { it.box!!.row to it.box!!.col }.toSet())
            assertTrue(name, board.specials.all { it.type == SpecialType.SKULL })
            assertEquals(name, shielded, board.shielded.size)
        }
        val five = setOf(0 to 3, 2 to 1, 3 to 0, 5 to 2, 6 to 4)
        check("sums-skulls", listOf(2, 3, 1, 2, 1), listOf(1, 3, 2, 1, 3, 2, 1), five, 0)
        check("sums-shields", listOf(2, 1, 1, 2, 3), listOf(1, 3, 1, 2, 3, 1, 2), setOf(3 to 4, 5 to 1), 12)
    }

    /** The genie gave two boxes under a shield to the bot. Their green has a tint too; without it the result stayed unknown. */
    @Test fun shieldedBoxesOfBothPlayersAreRead() {
        val board = read("../phone/sums-soldier.jpg")
        assertTrue("${board.confidence}", board.confidence >= 0.85)
        val mine = setOf(BoxId(2, 0), BoxId(6, 0))
        assertEquals(mine, board.shielded.filter { board.owners[it] == Player.ME }.toSet())
        assertEquals(8, board.shielded.size)
        assertEquals(21, board.owners.values.count { it == Player.OPPONENT })
        assertEquals(11, board.owners.values.count { it == Player.ME })
    }

    /**
     * The Las Vegas arena. The allowed lines glow, which must not count as drawn, and the newest line may be in its darkest phase.
     * The numbers in the closed boxes have to add up to the score that the game shows in the same picture.
     */
    @Test fun diceAndNumbersOfBoxesAreRead() {
        fun check(name: String, roll: Int, lines: Int, mine: Int, theirs: Int) {
            val board = read("../phone/$name.jpg")
            println("$name dice=${board.roll} lines=${board.occupied.size} confidence=${board.confidence}")
            assertTrue("$name ${board.confidence}", board.confidence >= 0.85)
            assertTrue(name, board.dice)
            assertEquals(name, roll, board.roll)
            assertEquals(name, lines, board.occupied.size)
            fun of(player: Player) = board.owners.filterValues { it == player }.keys.sumOf { board.values.getValue(it) }
            assertEquals(name, mine to theirs, of(Player.ME) to of(Player.OPPONENT))
        }
        check("dice-6", 6, 20, 0, 0)
        check("dice-2-blink", 2, 22, 0, 0)
        check("dice-1", 1, 24, 0, 0)
        check("dice-3", 3, 32, 0, 4)
        check("dice-1-late", 1, 39, 17, 4)
        check("dice-4", 4, 46, 14, 13)
        check("dice-5", 5, 48, 22, 13)
        // On 2026-12-29 the bot stopped here and lost two hearts: the turtle had tinted 14 boxes.
        check("dice-shields", 2, 62, 11, 63)
        assertEquals(14, read("../phone/dice-shields.jpg").shielded.size)
    }

    /** Lightning that runs over shielded boxes hides their numbers for a moment. */
    @Test fun numbersUnderLightningAreRemembered() {
        val detector = LatticeBoardDetector(DetectorProfile.THREE_HUNDRED_MIND)
        val (calm, lightning) = listOf("dice-shields", "dice-lightning").map { name ->
            val i = ImageIO.read(File("../classification/src/test/resources/phone/$name.jpg"))
            detector.detect(ArgbImage(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width)))!!
        }
        assertTrue("${lightning.confidence}", lightning.confidence >= 0.85)
        assertEquals(calm.values, lightning.values)
        assertEquals(calm.owners, lightning.owners)
    }

    /** No line can be drawn at a closed box. So one that cannot be read, for whatever reason, holds up the bot only for a moment. */
    @Test fun aClosedBoxThatStaysUnclearDoesNotStopTheBot() {
        val i = ImageIO.read(File("../classification/src/test/resources/phone/dice-5.jpg"))
        val clear = ArgbImage(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width))
        val hidden = LatticeBoardDetector(DetectorProfile.THREE_HUNDRED_MIND).detect(clear)!!.owners.keys.first()
        val dots = LatticeBoardDetector(DetectorProfile.THREE_HUNDRED_MIND).detect(clear)!!.dots
        val a = dots[hidden.row][hidden.col]
        i.createGraphics().apply { color = Color.ORANGE }.fillRect(a.x.toInt() + 30, a.y.toInt() + 30, 90, 90)
        val covered = ArgbImage(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width))
        for (seenBefore in listOf(false, true)) {
            val detector = LatticeBoardDetector(DetectorProfile.THREE_HUNDRED_MIND)
            val before = if (seenBefore) detector.detect(clear)!! else null
            assertTrue(detector.detect(covered)!!.confidence < 0.85)
            val later = (1..8).map { detector.detect(covered)!! }.last()
            assertTrue("${later.confidence}", later.confidence >= 0.85)
            assertEquals(48, later.occupied.size)
            assertEquals(before?.values?.get(hidden), later.values[hidden])
            assertEquals(before?.owners?.get(hidden), later.owners[hidden])
        }
    }

    @Test fun noDiceWhenPictureAndNumberDisagreeOrTheBoardIsCovered() {
        // Over the picture of the allowed line.
        val board = read("../phone/dice-3.jpg", covered = Rectangle(100, 2260, 115, 125))
        assertTrue(board.dice)
        assertEquals(null, board.roll)
        val info = read("../phone/dice-info.jpg")
        assertTrue("${info.confidence}", info.confidence < 0.85)
        assertTrue(!read("../phone/purple-your-turn.png").dice)
    }

    @Test fun boardsWithoutALegendHaveNoPoints() {
        for (name in listOf("your-turn-black.png", "christmas-your-turn.png", "jungle-5x5.png", "gifts-soldier-ready.jpg", "beetles.jpg")) {
            assertEquals(name, emptyMap<BoxId, Int>(), read("../phone/$name").values)
            assertEquals(name, emptySet<BoxId>(), read("../phone/$name").shielded)
        }
    }

    /** The jungle match is played on three square boards, one after the other. */
    @Test fun smallBoardsAreRead() {
        fun lines(name: String, dots: Int): Set<String> {
            val board = read("../phone/$name.png")
            assertEquals(name, dots to dots, board.geometry.dotRows to board.geometry.dotCols)
            assertTrue("$name ${board.confidence}", board.confidence >= 0.85)
            return board.occupied.map { "${it.orientation.name[0]}${it.row}${it.col}" }.toSet()
        }
        assertEquals(setOf("H01", "V01", "H21"), lines("jungle-2x2", 3))
        assertEquals(setOf("H00", "H01", "V00", "H11", "V11", "V12", "H20", "H21"), lines("jungle-2x2-blink", 3))
        assertEquals(12, lines("jungle-2x2-full", 3).size)
        assertEquals(
            setOf("V01", "V02", "V04", "H22", "H23", "V21", "H30", "H31", "V31", "V33"), lines("jungle-4x4", 5),
        )
        assertEquals(
            setOf(
                "H01", "H21", "H22", "H43", "H51", "H53",
                "V00", "V01", "V10", "V11", "V13", "V20", "V22", "V30", "V42", "V45",
            ),
            lines("jungle-5x5", 6),
        )
    }

    @Test fun blinkingGreenLineIsDrawn() {
        for (name in listOf("green-blink-1", "green-blink-2")) {
            val board = read("../phone/$name.png")
            assertTrue(name, Edge(Orientation.VERTICAL, 0, 3) in board.occupied)
            assertTrue("$name ${board.confidence}", board.confidence >= 0.85)
        }
    }

    /** The color-free reading may be unsure, but must never contradict a confident color reading. */
    @Test fun shapeNeverContradictsColor() {
        var wrong = 0
        var unsure = 0
        var total = 0
        val names = listOf("MATCH_BOARD/empty-board", "OPPONENT_TURN/early", "../phone/your-turn-black", "../phone/blink-pink",
            "../phone/blink-dim", "../phone/christmas-your-turn", "../phone/green-blink-1", "../phone/green-blink-2", "../phone/your-turn-timer-low")
        for (name in names) {
            val i = ImageIO.read(File("../classification/src/test/resources/fixtures/$name.png"))
            val image = ArgbImage(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width))
            val detector = LatticeBoardDetector(DetectorProfile.THREE_HUNDRED_MIND)
            val board = detector.detect(image)!!
            if (board.confidence < 0.85) continue
            for (e in board.geometry.allEdges()) {
                val a = board.dots[e.row][e.col]
                val b = if (e.orientation == Orientation.HORIZONTAL) board.dots[e.row][e.col + 1] else board.dots[e.row + 1][e.col]
                val shape = detector.readEdgeShape(image, a, b)
                total++
                if (shape == LatticeBoardDetector.EdgeReading.UNCLEAR) unsure++ else if ((shape == LatticeBoardDetector.EdgeReading.DRAWN) != (e in board.occupied)) wrong++
            }
        }
        println("SHAPE total=$total unsure=$unsure wrong=$wrong")
        assertEquals(0, wrong)
    }

    /** With every fading color removed from the profile, the shape alone still finds the line. */
    @Test fun lineOfUnknownColorIsFoundByShape() {
        val profile = DetectorProfile.THREE_HUNDRED_MIND.copy(pulsingLineColors = emptyList())
        for ((name, line) in listOf(
            "blink-dim" to Edge(Orientation.HORIZONTAL, 5, 0),
            "green-blink-1" to Edge(Orientation.VERTICAL, 0, 3),
            "green-blink-2" to Edge(Orientation.VERTICAL, 0, 3),
        )) {
            val board = read("../phone/$name.png", profile)
            assertTrue(name, line in board.occupied)
            assertTrue("$name ${board.confidence}", board.confidence >= 0.85)
        }
    }

    @Test fun purpleThemeIsRead() {
        for (name in listOf("purple-your-turn", "purple-red-flash")) {
            val board = read("../phone/$name.png")
            println("$name lines=${board.occupied.size} confidence=${board.confidence}")
            // The red "hurry up" flash may make it unsure, but never confidently wrong.
            if (name == "purple-your-turn" || board.confidence >= 0.85) assertEquals(name, 24, board.occupied.size)
        }
        assertTrue(read("../phone/purple-your-turn.png").confidence >= 0.85)
        assertTrue(read("../phone/purple-times-up.png").confidence < 0.85)
    }

    /**
     * SYNTHETIC themes: the board, dashes and dots of real captures get other colors, while lines and
     * fills keep theirs, as in the game. The reading must not change.
     */
    @Test fun unseenThemesAreRead() {
        val themes = mapOf<String, (Int, Int, Int) -> Int>(
            "blue" to { r, g, b -> rgb(g, b, r) },
            "green" to { r, g, b -> rgb(b, r, g) },
            "teal" to { r, g, b -> rgb(g, r, r) },
            "olive" to { r, g, b -> rgb(r, r, g) },
            "grey" to { r, g, b -> rgb(r, r, r) },
            "violet" to { r, g, b -> rgb(r, g, r) },
        )
        val names = listOf("../phone/christmas-your-turn", "../phone/purple-your-turn", "../phone/green-blink-1",
            "../phone/blink-dim", "../phone/your-turn-black", "MATCH_BOARD/empty-board", "OPPONENT_TURN/early")
        val problems = ArrayList<String>()
        for (name in names) {
            val i = ImageIO.read(File("../classification/src/test/resources/fixtures/$name.png"))
            val pixels = i.getRGB(0, 0, i.width, i.height, null, 0, i.width)
            val expected = LatticeBoardDetector(DetectorProfile.THREE_HUNDRED_MIND).detect(ArgbImage(i.width, i.height, pixels))!!
            for ((theme, change) in themes) {
                val recolored = IntArray(pixels.size) { n ->
                    val p = pixels[n]
                    val share = backdropShare(p)
                    if (share == 0f || onDrawnLine(expected, n % i.width, n / i.width)) p else blend(p, change(p shr 16 and 255, p shr 8 and 255, p and 255), share)
                }
                if (System.getenv("DBG") != null) println("DBG ==== $name $theme")
                val board = LatticeBoardDetector(DetectorProfile.THREE_HUNDRED_MIND).detect(ArgbImage(i.width, i.height, recolored))
                if (board == null || board.occupied != expected.occupied || board.confidence < 0.85) {
                    problems += "$name $theme: ${board?.confidence} extra=${board?.occupied?.minus(expected.occupied)} missing=${board?.let { expected.occupied - it.occupied }}"
                }
            }
        }
        problems.forEach { println("THEME $it") }
        println("THEME problems ${problems.size} of ${names.size * themes.size}")
        assertEquals(0, problems.size)
    }

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** The band and end dots of a drawn line, which look the same in every theme. */
    private fun onDrawnLine(board: BoardObservation, x: Int, y: Int): Boolean {
        val first = board.dots.first().first()
        val last = board.dots.last().last()
        val pitchX = (last.x - first.x) / board.geometry.boxCols
        val pitchY = (last.y - first.y) / board.geometry.boxRows
        val col = (x - first.x) / pitchX
        val row = (y - first.y) / pitchY
        val r = Math.round(row)
        val c = Math.round(col)
        val horizontal = Edge(Orientation.HORIZONTAL, r, Math.floor(col.toDouble()).toInt())
        val vertical = Edge(Orientation.VERTICAL, Math.floor(row.toDouble()).toInt(), c)
        return (kotlin.math.abs(row - r) * pitchY <= 19 && horizontal in board.occupied) ||
            (kotlin.math.abs(col - c) * pitchX <= 19 && vertical in board.occupied)
    }

    private fun blend(from: Int, to: Int, share: Float): Int {
        fun mix(shift: Int) = (from shr shift and 255).let { (it + ((to shr shift and 255) - it) * share).toInt() }
        return rgb(mix(16), mix(8), mix(0))
    }

    /**
     * 1 for the dark box, dash and backdrop colors of the captured themes and their colored dots,
     * falling smoothly to 0, so that glows keep soft edges as they would in a real theme.
     */
    private fun backdropShare(p: Int): Float {
        fun share(c: Int, full: Float, none: Float): Float {
            val r = (p shr 16 and 255) - (c shr 16 and 255)
            val g = (p shr 8 and 255) - (c shr 8 and 255)
            val b = (p and 255) - (c and 255)
            return ((none - kotlin.math.sqrt((r * r + g * g + b * b).toFloat())) / (none - full)).coerceIn(0f, 1f)
        }
        val dark = listOf(0x360404, 0x6E1C12, 0x5A403F, 0x8A4A40, 0x7C5653, 0x870808, 0x9C3535, 0x420C2D, 0x791163, 0x683A56, 0x944081)
        return maxOf(dark.maxOf { share(it, 26f, 60f) }, listOf(0xE8C6B0, 0xFEC9C9, 0xDEBCFE).maxOf { share(it, 10f, 20f) })
    }

    companion object {
        @BeforeClass @JvmStatic fun load() = nu.pattern.OpenCV.loadLocally()
    }
}
