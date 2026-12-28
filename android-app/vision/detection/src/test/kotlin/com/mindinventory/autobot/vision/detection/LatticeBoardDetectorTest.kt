package com.mindinventory.autobot.vision.detection

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation.HORIZONTAL
import com.mindinventory.autobot.core.models.Orientation.VERTICAL
import com.mindinventory.autobot.core.models.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.random.Random

/** Plain shapes drawn in code; no resemblance to any real game is intended. */
private class Canvas(val width: Int, val height: Int, background: Int = 0xFFFFFF) {
    val pixels = IntArray(width * height) { background or (0xFF shl 24) }

    fun rect(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
        for (y in maxOf(0, y0) until minOf(height, y1)) for (x in maxOf(0, x0) until minOf(width, x1)) {
            pixels[y * width + x] = color or (0xFF shl 24)
        }
    }

    fun circle(cx: Int, cy: Int, r: Int, color: Int) {
        for (y in cy - r..cy + r) for (x in cx - r..cx + r) {
            if ((x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r) rect(x, y, x + 1, y + 1, color)
        }
    }

    fun image() = ArgbImage(width, height, pixels)
}

private const val DOT = 0x303030
private const val LINE = 0x1E5AC8
private const val MINE = 0x96BEFF
private const val THEIRS = 0xFFAAAA

private class Scene(
    val rows: Int = 8,
    val cols: Int = 6,
    val width: Int = 720,
    val height: Int = 1280,
    val occupied: Set<Edge> = emptySet(),
    val owners: Map<BoxId, Player> = emptyMap(),
    val lineColor: Int = LINE,
    val hiddenDots: Set<Pair<Int, Int>> = emptySet(),
    val extra: Canvas.() -> Unit = {},
) {
    val pitch = minOf(width / (cols + 1), height * 7 / 10 / rows)
    val left = (width - pitch * (cols - 1)) / 2
    val top = (height - pitch * (rows - 1)) / 2
    val radius = maxOf(4, pitch / 9)
    val thickness = maxOf(3, pitch / 14)
    fun x(c: Int) = left + c * pitch
    fun y(r: Int) = top + r * pitch

    fun image(): ArgbImage {
        val canvas = Canvas(width, height)
        owners.forEach { (box, player) ->
            val inset = pitch / 8
            canvas.rect(
                x(box.col) + inset, y(box.row) + inset, x(box.col + 1) - inset, y(box.row + 1) - inset,
                if (player == Player.ME) MINE else THEIRS,
            )
        }
        occupied.forEach { segment(canvas, it, 0f, 1f) }
        for (r in 0 until rows) for (c in 0 until cols) {
            if (r to c !in hiddenDots) canvas.circle(x(c), y(r), radius, DOT)
        }
        canvas.extra()
        return canvas.image()
    }

    fun segment(canvas: Canvas, e: Edge, from: Float, to: Float, color: Int = lineColor) {
        val a = (pitch * from).roundToInt()
        val b = (pitch * to).roundToInt()
        val h = thickness / 2
        if (e.orientation == HORIZONTAL) {
            canvas.rect(x(e.col) + a, y(e.row) - h, x(e.col) + b, y(e.row) - h + thickness, color)
        } else {
            canvas.rect(x(e.col) - h, y(e.row) + a, x(e.col) - h + thickness, y(e.row) + b, color)
        }
    }
}

class LatticeBoardDetectorTest {
    companion object {
        @BeforeClass @JvmStatic fun load() = nu.pattern.OpenCV.loadLocally()
    }

    private val detector = LatticeBoardDetector()

    private fun randomEdges(geometry: BoardGeometry, seed: Int): Set<Edge> {
        val random = Random(seed)
        return geometry.allEdges().filter { random.nextInt(3) == 0 }.toSet()
    }

    /** Draws a consistent position and checks that it is read back exactly. */
    private fun roundTrip(rows: Int, cols: Int, width: Int, height: Int, seed: Int, lineColor: Int = LINE) {
        val geometry = BoardGeometry(rows, cols)
        val edges = randomEdges(geometry, seed) +
            geometry.edgesOf(BoxId(0, 0)) + geometry.edgesOf(BoxId(rows - 2, cols - 2))
        val owners = geometry.allBoxes().filter { box -> geometry.edgesOf(box).all { it in edges } }
            .associateWith { if ((it.row + it.col) % 2 == 0) Player.ME else Player.OPPONENT }
        val scene = Scene(rows, cols, width, height, edges, owners, lineColor)
        val result = detector.detect(scene.image())
        assertNotNull(result)
        assertEquals(geometry, result!!.geometry)
        assertEquals(edges, result.occupied)
        assertEquals(owners, result.owners)
        assertTrue("confidence ${result.confidence}", result.confidence > 0.9)
        assertEquals(scene.x(1).toFloat(), result.dots[1][1].x, 3f)
        assertEquals(scene.y(1).toFloat(), result.dots[1][1].y, 3f)
        assertTrue(result.specials.isEmpty())
    }

    @Test fun referenceSizeAt720p() = roundTrip(8, 6, 720, 1280, 1)
    @Test fun referenceSizeAt1080p() = roundTrip(8, 6, 1080, 2400, 2)
    @Test fun referenceSizeAtLowResolution() = roundTrip(8, 6, 360, 640, 3)
    @Test fun smallBoard() = roundTrip(3, 3, 480, 800, 4)
    @Test fun wideBoardInLandscape() = roundTrip(5, 9, 1600, 900, 5)
    @Test fun linesInTheSameColorAsDots() = roundTrip(6, 5, 720, 1280, 6, lineColor = DOT)

    @Test fun emptyBoard() {
        val result = detector.detect(Scene().image())!!
        assertEquals(BoardGeometry(8, 6), result.geometry)
        assertTrue(result.occupied.isEmpty())
        assertTrue(result.confidence > 0.9)
    }

    @Test fun horizontalAndVerticalEdgesAreNotConfused() {
        val edges = setOf(Edge(HORIZONTAL, 2, 3), Edge(VERTICAL, 4, 1), Edge(VERTICAL, 0, 5), Edge(HORIZONTAL, 7, 0))
        assertEquals(edges, detector.detect(Scene(occupied = edges).image())!!.occupied)
    }

    @Test fun uiNoiseIsRejected() {
        val scene = Scene(occupied = setOf(Edge(HORIZONTAL, 1, 1))) {
            val random = Random(9)
            repeat(400) { val x = random.nextInt(width); val y = random.nextInt(height); rect(x, y, x + 1, y + 1, DOT) }
            circle(50, 50, 30, DOT)
            circle(650, 60, 8, DOT)
            circle(200, 1230, 8, DOT)
            rect(100, 1180, 620, 1200, DOT)
        }
        val result = detector.detect(scene.image())!!
        assertEquals(BoardGeometry(8, 6), result.geometry)
        assertEquals(scene.occupied, result.occupied)
    }

    @Test fun noLatticeGivesNull() {
        assertNull(detector.detect(Canvas(720, 1280).image()))
        val scattered = Canvas(720, 1280)
        val random = Random(11)
        repeat(25) { scattered.circle(random.nextInt(40, 680), random.nextInt(40, 1240), 9, DOT) }
        assertNull(detector.detect(scattered.image()))
    }

    @Test fun partialEdgeLowersConfidence() {
        val base = Scene()
        val scene = Scene { base.segment(this, Edge(HORIZONTAL, 3, 2), 0f, 0.55f) }
        val result = detector.detect(scene.image())!!
        assertTrue(Edge(HORIZONTAL, 3, 2) !in result.occupied)
        assertTrue(result.confidence <= 0.6)
    }

    @Test fun unknownColorOnAnEdgeLowersConfidence() {
        val base = Scene()
        val scene = Scene { base.segment(this, Edge(VERTICAL, 2, 2), 0f, 1f, color = 0x20A020) }
        assertTrue(detector.detect(scene.image())!!.confidence <= 0.6)
    }

    @Test fun enclosedBoxWithoutOwnerLowersConfidence() {
        val scene = Scene(occupied = BoardGeometry(8, 6).edgesOf(BoxId(2, 2)).toSet())
        val result = detector.detect(scene.image())!!
        assertTrue(result.owners.isEmpty())
        assertTrue(result.confidence <= 0.6)
    }

    @Test fun ownerWithoutFourEdgesIsNotReported() {
        val result = detector.detect(Scene(owners = mapOf(BoxId(1, 1) to Player.ME)).image())!!
        assertTrue(result.owners.isEmpty())
        assertTrue(result.confidence <= 0.6)
    }

    @Test fun missingDotLowersConfidence() {
        val result = detector.detect(Scene(hiddenDots = setOf(3 to 3)).image())!!
        assertEquals(BoardGeometry(8, 6), result.geometry)
        assertTrue(result.confidence <= 0.6)
    }

    @Test fun undetectedOuterRowWithLinesLowersConfidence() {
        val scene = Scene(
            occupied = setOf(Edge(VERTICAL, 0, 0), Edge(VERTICAL, 0, 3)),
            hiddenDots = (0 until 6).map { 0 to it }.toSet(),
        )
        val result = detector.detect(scene.image())!!
        assertEquals(7, result.geometry.dotRows)
        assertTrue(result.confidence <= 0.3)
    }

    @Test fun unexpectedSizeLowersConfidence() {
        val strict = LatticeBoardDetector(DetectorProfile(expectedDotRows = 8, expectedDotCols = 6))
        assertTrue(strict.detect(Scene(5, 5).image())!!.confidence <= 0.2)
    }

    @Test fun profileRoundTripsThroughProperties() {
        val profile = DetectorProfile(dotColors = listOf(0x000000, 0xABCDEF), colorTolerance = 20, ownerFraction = 0.7)
        assertEquals(profile, DetectorProfile.fromPropertiesString(profile.toPropertiesString()))
        assertEquals(DetectorProfile(), DetectorProfile.fromPropertiesString(""))
    }
}
