package com.mindinventory.autobot.vision.detection

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.BoardDetector
import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.PixelPoint
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Reads an axis-aligned Dots and Boxes board of any size from a screenshot.
 *
 * The OpenCV native library must be loaded before [detect] is called.
 *
 * With [DetectorProfile.boxLegend], boxes with a picture get the points that the [BoxLegend] on the screen shows.
 * With [DetectorProfile.multipliers], boxes get the points that the [Multipliers] of their column and row give, and skulls are found.
 * With [DetectorProfile.dice], the [DiceBar] below the board is read, and closed boxes get the number they show.
 * Of the special elements only gifts are identified, when [DetectorProfile.giftBoxes] is set. Others
 * (hearts, spiders, beetles) are NOT: an empty [BoardObservation.specials] does not mean the board has none.
 *
 * Confidence is a heuristic score, not a probability. Any single ambiguity (unclear edge, unclear or
 * inconsistent box, missing dot) brings it to 0.6 or lower.
 */
class LatticeBoardDetector(private val profile: DetectorProfile = DetectorProfile()) : BoardDetector {

    /** The last complete grid. Dots do not move during a match, and finding them is the slow part. */
    private var known: Lattice? = null
    private var knownSize = 0 to 0
    private var lastDrawn: Set<Edge> = emptySet()

    /** Colors that may be seen on a free edge or an empty box of the current theme. */
    private var background: List<Int> = profile.backgroundColors
    private var boxColors: List<Int> = emptyList()

    /** With dice: the owner and number that each closed box showed last, and for how many pictures in a row it could not be read. */
    private val shown = HashMap<BoxId, DiceBox>()
    private val unread = HashMap<BoxId, Int>()

    override fun detect(image: ArgbImage): BoardObservation? {
        val lattice = known?.takeIf { knownSize == image.width to image.height && stillThere(image, it) }
            ?: findLattice(image)?.also {
                val complete = it.missing == 0 && !it.trimmedSuspicious && (isExpected(it) || isSquareBoard(it))
                known = if (complete) it else null
                knownSize = image.width to image.height
            }
            ?: return null
        val geometry = BoardGeometry(lattice.rows, lattice.cols)
        val dots = lattice.points()
        val pitchX = (dots[0][lattice.cols - 1].x - dots[0][0].x) / geometry.boxCols
        val pitchY = (dots[lattice.rows - 1][0].y - dots[0][0].y) / geometry.boxRows
        val dotRadius = lattice.dotSize / 2f

        if (profile.adaptToTheme) learnTheme(image, dots, pitchX, pitchY)

        val bar = if (profile.dice) DiceBar.find(image) else null
        var ambiguities = 0
        val occupied = HashSet<Edge>()
        for (edge in geometry.allEdges()) {
            val a = dots[edge.row][edge.col]
            val b = if (edge.orientation == Orientation.HORIZONTAL) dots[edge.row][edge.col + 1]
            else dots[edge.row + 1][edge.col]
            if (bar != null) {
                if (isStriped(image, a, b)) {
                    occupied.add(edge)
                    continue
                }
                // The lines that the dice allow glow, which has the shape of a line.
                if (isGlow(image, a, b)) continue
            }
            val reading = if (profile.adaptToTheme) readEdgeInTheme(image, a, b, dotRadius) else readEdge(image, a, b, dotRadius)
            when (reading) {
                EdgeReading.DRAWN -> occupied.add(edge)
                // A faded line can have the color of the background; its shape still shows it.
                EdgeReading.FREE -> if (profile.resolveUnclearLines &&
                    readEdgeShape(image, a, b) == EdgeReading.DRAWN
                ) occupied.add(edge)
                EdgeReading.UNCLEAR -> {
                    // A color that is not known, such as a new theme or a fading line.
                    val drawn = profile.resolveUnclearLines &&
                        (edge in lastDrawn || readEdgeShape(image, a, b) == EdgeReading.DRAWN)
                    if (drawn) occupied.add(edge) else ambiguities++
                }
            }
        }

        val owners = HashMap<BoxId, Player>()
        val specials = ArrayList<SpecialElement>()
        val values = HashMap<BoxId, Int>()
        val shielded = HashSet<BoxId>()
        val legend = if (profile.boxLegend) BoxLegend.find(image) else null
        val multipliers = if (profile.multipliers && legend == null) Multipliers.find(image, dots) else null
        for (box in geometry.allBoxes()) {
            val enclosed = geometry.edgesOf(box).all { it in occupied }
            if (legend != null) {
                val content = legend.read(image, dots[box.row][box.col], dots[box.row + 1][box.col + 1])
                content.points?.let { values[box] = it }
                // A box can be closed before its color appears, but it is never colored with a side missing.
                if (content.owner != null) if (enclosed) owners[box] = content.owner else ambiguities++
                continue
            }
            if (bar != null) {
                val content = readNumber(image, box, dots[box.row][box.col], dots[box.row + 1][box.col + 1], enclosed)
                if (content == null) ambiguities++
                content?.owner?.let { owners[box] = it }
                content?.points?.let { values[box] = it }
                if (content?.shielded == true) shielded.add(box)
                continue
            }
            multipliers?.pointsOf(box.row, box.col)?.let { values[box] = it }
            val reading = readBox(image, dots[box.row][box.col], dots[box.row + 1][box.col + 1])
            if (reading.shielded && enclosed) {
                shielded.add(box)
                owners[box] = reading.owner!!
                continue
            }
            if (reading.gift && !enclosed) specials.add(SpecialElement(SpecialType.GIFT, box))
            if (multipliers?.added == true && !enclosed && isSkull(image, dots[box.row][box.col], dots[box.row + 1][box.col + 1])) {
                specials.add(SpecialElement(SpecialType.SKULL, box))
            }
            when {
                reading.owner != null && enclosed -> owners[box] = reading.owner
                profile.adaptToTheme -> {
                    // Something may stand in the box (item, cobweb). What must not happen: a filled box
                    // with a side missing, or four sides around an untouched box, or a fill in progress.
                    if (reading.owner != null || (enclosed && (reading.plain || reading.unclear))) ambiguities++
                }
                reading.unclear -> ambiguities++
                reading.owner != null || (enclosed && !reading.blocked) -> ambiguities++
            }
        }

        var confidence = 0.99 * 0.6.pow(ambiguities) * 0.6.pow(lattice.missing)
        if (lattice.trimmedSuspicious) confidence *= 0.6
        val wrongRows = profile.expectedDotRows != 0 && profile.expectedDotRows != lattice.rows
        val wrongCols = profile.expectedDotCols != 0 && profile.expectedDotCols != lattice.cols
        // On an unknown theme the backdrop can look like a line; the known board size is a better check.
        val square = isSquareBoard(lattice)
        val sizeKnown = square || isExpected(lattice)
        val checkOutside = !(profile.adaptToTheme && sizeKnown)
        if (checkOutside && hasLinesOutside(image, dots, pitchX, pitchY, dotRadius)) confidence *= 0.3
        // A small grid could also be a part of a larger one.
        if (square && hasDotsOutside(image, dots, pitchX, pitchY)) confidence *= 0.2
        if ((wrongRows || wrongCols) && !square) confidence = min(confidence, 0.2)

        if (confidence >= REMEMBER_CONFIDENCE) lastDrawn = occupied
        val free = if (bar == null) emptySet() else geometry.allEdges().filter { it !in occupied }.map { it.orientation }.toSet()
        return BoardObservation(
            geometry, occupied, owners, specials, dots, confidence.coerceIn(0.0, 1.0), values, shielded,
            dice = bar != null, roll = bar?.roll(free),
        )
    }

    private fun isExpected(lattice: Lattice) = profile.expectedDotRows != 0 && profile.expectedDotCols != 0 &&
        lattice.rows == profile.expectedDotRows && lattice.cols == profile.expectedDotCols

    private fun isSquareBoard(lattice: Lattice) = lattice.rows == lattice.cols && lattice.rows in profile.squareBoards

    private fun hasDotsOutside(image: ArgbImage, dots: List<List<PixelPoint>>, pitchX: Float, pitchY: Float): Boolean {
        fun dot(x: Float, y: Float) = pixelAt(image, x.roundToInt(), y.roundToInt())?.let(::isDot) == true
        return dots.any { dot(it.first().x - pitchX, it.first().y) || dot(it.last().x + pitchX, it.last().y) } ||
            dots.first().any { dot(it.x, it.y - pitchY) } || dots.last().any { dot(it.x, it.y + pitchY) }
    }

    /** Every dot of a grid found earlier is still dot colored at its center. */
    private fun stillThere(image: ArgbImage, lattice: Lattice): Boolean = lattice.found.values.all { dot ->
        val pixel = pixelAt(image, dot.x.roundToInt(), dot.y.roundToInt())
        pixel != null && isDot(pixel)
    }

    private fun isDot(pixel: Int): Boolean =
        if (profile.adaptToTheme) minOf(pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF) >= PALE
        else matches(pixel, profile.dotColors)

    /**
     * Finds the two checkerboard colors as the most common ones near the corners of the boxes of each
     * parity, and the backdrop just outside. Late in a match few boxes are still empty; then the colors
     * learned earlier are kept.
     */
    private fun learnTheme(image: ArgbImage, dots: List<List<PixelPoint>>, pitchX: Float, pitchY: Float) {
        val samples = Array(3) { ArrayList<Int>() }
        fun sample(kind: Int, x: Float, y: Float) {
            val pixel = pixelAt(image, x.roundToInt(), y.roundToInt()) ?: return
            if (!matches(pixel, profile.meFillColors) && !matches(pixel, profile.opponentFillColors)) samples[kind].add(pixel)
        }
        val rows = dots.size
        val cols = dots[0].size
        for (r in 0 until rows - 1) for (c in 0 until cols - 1) {
            val at = dots[r][c]
            for (dx in CORNERS) for (dy in CORNERS) sample((r + c) % 2, at.x + dx * pitchX, at.y + dy * pitchY)
        }
        for (r in 0 until rows - 1) for (t in CORNERS) {
            sample(2, dots[r][0].x - OUTSIDE * pitchX, dots[r][0].y + t * pitchY)
            sample(2, dots[r][cols - 1].x + OUTSIDE * pitchX, dots[r][cols - 1].y + t * pitchY)
        }
        for (c in 0 until cols - 1) for (t in CORNERS) {
            sample(2, dots[0][c].x + t * pitchX, dots[0][c].y - OUTSIDE * pitchY)
            sample(2, dots[rows - 1][c].x + t * pitchX, dots[rows - 1][c].y + OUTSIDE * pitchY)
        }
        val common = samples.map(::mostCommon)
        if (common[0] == null || common[1] == null) return
        boxColors = listOf(common[0]!!, common[1]!!)
        // The dashed guides are the color below them mixed with about a fifth of white.
        background = profile.backgroundColors + common.filterNotNull().flatMap { listOf(it, lighter(it, 0.1f), lighter(it, 0.2f)) }
    }

    private fun mostCommon(samples: List<Int>): Int? {
        val best = samples.distinct().maxByOrNull { c -> samples.count { matches(it, listOf(c), THEME_TOLERANCE) } } ?: return null
        return best.takeIf { c -> samples.count { matches(it, listOf(c), THEME_TOLERANCE) } >= MIN_THEME_SAMPLES }
    }

    private fun lighter(color: Int, share: Float): Int {
        fun mix(shift: Int) = (color shr shift and 0xFF).let { it + ((255 - it) * share).roundToInt() }
        return (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /** Line colored. In a learned theme it must also not be closer to one of the theme's own colors. */
    private fun isLine(pixel: Int): Boolean = if (profile.adaptToTheme) {
        matches(pixel, profile.lineColors) && nearest(pixel, profile.lineColors) <= nearest(pixel, background)
    } else {
        matches(pixel, profile.lineColors) || matches(pixel, profile.pulsingLineColors, PULSING_TOLERANCE)
    }

    private fun isPulsing(pixel: Int): Boolean = matches(pixel, profile.pulsingLineColors, PULSING_TOLERANCE) &&
        nearest(pixel, profile.pulsingLineColors) <= nearest(pixel, background)

    private fun nearest(pixel: Int, colors: List<Int>): Int = colors.minOfOrNull { distance(pixel, it) } ?: Int.MAX_VALUE

    /**
     * Masks dot colored pixels and tries several morphological openings, because drawn lines may share
     * the dot color and join the dots into one shape until the lines are eroded away.
     */
    private fun findLattice(image: ArgbImage): Lattice? {
        val bytes = ByteArray(image.pixels.size) { if (isDot(image.pixels[it])) -1 else 0 }
        val mask = Mat(image.height, image.width, CvType.CV_8UC1)
        mask.put(0, 0, bytes)
        val shortSide = min(image.width, image.height)
        var best: Lattice? = null
        for (kernelSize in KERNELS) {
            if (kernelSize > shortSide / 12) break
            val opened = Mat()
            if (kernelSize == 0) {
                mask.copyTo(opened)
            } else {
                val kernel = Imgproc.getStructuringElement(
                    Imgproc.MORPH_ELLIPSE, Size(kernelSize.toDouble(), kernelSize.toDouble()),
                )
                Imgproc.morphologyEx(mask, opened, Imgproc.MORPH_OPEN, kernel)
                kernel.release()
            }
            val lattice = Lattice.fit(blobs(opened, shortSide), profile.minDotsPerSide, profile.minLatticeFill)
            opened.release()
            if (lattice != null && (best == null || lattice.found.size > best.found.size)) best = lattice
            // Every dot of the known board size was found; larger openings cannot do better.
            val expected = profile.expectedDotRows * profile.expectedDotCols
            if (expected > 0 && lattice != null && lattice.rows == profile.expectedDotRows &&
                lattice.cols == profile.expectedDotCols && lattice.found.size == expected
            ) break
        }
        mask.release()
        return best
    }

    /** Roughly round, solid connected components. */
    private fun blobs(mask: Mat, shortSide: Int): List<Blob> {
        val labels = Mat()
        val stats = Mat()
        val centroids = Mat()
        val count = Imgproc.connectedComponentsWithStats(mask, labels, stats, centroids)
        val result = ArrayList<Blob>()
        val row = IntArray(5)
        val center = DoubleArray(2)
        for (i in 1 until count) {
            stats.get(i, 0, row)
            val width = row[Imgproc.CC_STAT_WIDTH]
            val height = row[Imgproc.CC_STAT_HEIGHT]
            val area = row[Imgproc.CC_STAT_AREA]
            if (width < 4 || height < 4 || max(width, height) > shortSide / 8) continue
            if (min(width, height).toDouble() / max(width, height) < 0.75) continue
            if (area.toDouble() / (width * height) !in 0.55..0.95) continue
            centroids.get(i, 0, center)
            result.add(Blob(center[0].toFloat(), center[1].toFloat(), (width + height) / 2f))
        }
        labels.release()
        stats.release()
        centroids.release()
        return result
    }

    internal enum class EdgeReading { DRAWN, FREE, UNCLEAR }

    private fun readEdge(image: ArgbImage, a: PixelPoint, b: PixelPoint, dotRadius: Float): EdgeReading {
        val horizontal = abs(b.x - a.x) > abs(b.y - a.y)
        val length = if (horizontal) b.x - a.x else b.y - a.y
        val margin = (1.5f * dotRadius / length).coerceIn(0.2f, 0.4f)
        val band = max(2, (length * 0.08f).roundToInt())
        var line = 0
        var unknown = 0
        for (i in 0 until SAMPLES) {
            val t = margin + (1 - 2 * margin) * i / (SAMPLES - 1)
            val x = (a.x + (b.x - a.x) * t).roundToInt()
            val y = (a.y + (b.y - a.y) * t).roundToInt()
            // Two adjacent line pixels are required so single pixel noise does not count.
            var run = 0
            var isLine = false
            for (offset in -band..band) {
                val pixel = if (horizontal) pixelAt(image, x, y + offset) else pixelAt(image, x + offset, y)
                run = if (pixel != null && isLine(pixel)) run + 1 else 0
                if (run >= 2) isLine = true
            }
            if (isLine) {
                line++
            } else {
                val pixel = pixelAt(image, x, y)
                if (pixel == null || !matches(pixel, background)) unknown++
            }
        }
        val lineFraction = line.toDouble() / SAMPLES
        return when {
            lineFraction >= profile.occupiedFraction -> EdgeReading.DRAWN
            lineFraction <= profile.freeFraction &&
                unknown.toDouble() / SAMPLES <= profile.maxUnknownFraction -> EdgeReading.FREE
            else -> EdgeReading.UNCLEAR
        }
    }

    /**
     * The full line colors decide first, then the shape. The dark phases of a blinking line can equal a
     * theme's backdrop, so they count only when seen at two of three points across the line: both sides and the center.
     */
    private fun readEdgeInTheme(image: ArgbImage, a: PixelPoint, b: PixelPoint, dotRadius: Float): EdgeReading {
        val byColor = readEdge(image, a, b, dotRadius)
        if (byColor == EdgeReading.DRAWN) return byColor
        val shape = readEdgeShape(image, a, b)
        if (shape == EdgeReading.DRAWN) return shape
        val horizontal = abs(b.x - a.x) > abs(b.y - a.y)
        val length = if (horizontal) b.x - a.x else b.y - a.y
        var pulsing = 0
        for (i in 0 until SAMPLES) {
            val t = 0.25f + 0.5f * i / (SAMPLES - 1)
            val x = a.x + (b.x - a.x) * t
            val y = a.y + (b.y - a.y) * t
            val across = floatArrayOf(-NEAR, 0f, NEAR).count { side ->
                val dx = if (horizontal) 0f else side * length
                val dy = if (horizontal) side * length else 0f
                pixelAt(image, (x + dx).roundToInt(), (y + dy).roundToInt())?.let(::isPulsing) == true
            }
            if (across >= 2) pulsing++
        }
        return if (shape != EdgeReading.FREE && pulsing >= SAMPLES * SHAPE_SHARE) EdgeReading.DRAWN else byColor
    }

    /**
     * Reads an edge without knowing any color. A drawn line is a wide band, so next to the center line
     * the color differs from the box further out, on both sides. A free edge has only a thin guide,
     * so there it equals the box.
     */
    internal fun readEdgeShape(image: ArgbImage, a: PixelPoint, b: PixelPoint): EdgeReading {
        val horizontal = abs(b.x - a.x) > abs(b.y - a.y)
        val length = if (horizontal) b.x - a.x else b.y - a.y
        var band = 0
        var plain = 0
        for (i in 0 until SAMPLES) {
            val t = 0.25f + 0.5f * i / (SAMPLES - 1)
            fun at(offset: Float): Int? {
                val along = if (horizontal) a.x + length * t else a.y + length * t
                val across = (if (horizontal) a.y + (b.y - a.y) * t else a.x + (b.x - a.x) * t) + offset * length
                return if (horizontal) pixelAt(image, along.roundToInt(), across.roundToInt())
                else pixelAt(image, across.roundToInt(), along.roundToInt())
            }
            fun step(side: Int): Int {
                val near = at(side * NEAR) ?: return -1
                val far = at(side * FAR) ?: return -1
                return abs((near shr 16 and 0xFF) - (far shr 16 and 0xFF)) +
                    abs((near shr 8 and 0xFF) - (far shr 8 and 0xFF)) + abs((near and 0xFF) - (far and 0xFF))
            }
            val before = step(-1)
            val after = step(1)
            if (before >= BAND_STEP && after >= BAND_STEP) band++
            if (before in 0..PLAIN_STEP && after in 0..PLAIN_STEP) plain++
        }
        return when {
            band >= SAMPLES * SHAPE_SHARE -> EdgeReading.DRAWN
            plain >= SAMPLES * SHAPE_SHARE -> EdgeReading.FREE
            else -> EdgeReading.UNCLEAR
        }
    }

    /**
     * What a box shows where dice decide, or null while that is not clear, such as during the animation of closing it. No line can be
     * drawn at a closed box, so one that stays unclear does not hold up the match: it counts as what it showed last, or as unknown.
     */
    private fun readNumber(image: ArgbImage, box: BoxId, topLeft: PixelPoint, bottomRight: PixelPoint, enclosed: Boolean): DiceBox? {
        val content = DiceBox.read(image, topLeft, bottomRight)
        if (!enclosed) {
            shown.remove(box)
            unread.remove(box)
            return content.takeIf { it.owner == null }
        }
        if (content.owner != null && content.points != null) {
            unread.remove(box)
            shown[box] = content
            return content
        }
        val before = shown[box]
        if (content.owner != null && before?.points != null) return DiceBox(content.owner, before.points, content.shielded)
        return (before ?: content).takeIf { unread.merge(box, 1, Int::plus)!! > PATIENCE }
    }

    /** The colors along an edge, beside the dashes in its middle, for each side: at [offset] edge lengths from the center line. */
    private fun beside(image: ArgbImage, a: PixelPoint, b: PixelPoint, offset: Float): IntArray? {
        val horizontal = abs(b.x - a.x) > abs(b.y - a.y)
        val length = if (horizontal) b.x - a.x else b.y - a.y
        return IntArray(STRIPE_SAMPLES) { i ->
            val along = length * (0.25f + 0.5f * i / (STRIPE_SAMPLES - 1))
            val x = if (horizontal) a.x + along else a.x + offset * length
            val y = if (horizontal) a.y + offset * length else a.y + along
            pixelAt(image, x.roundToInt(), y.roundToInt()) ?: return null
        }
    }

    /** A drawn line of the Las Vegas arena has stripes of two colors, also in the darkest phase of its blinking. */
    private fun isStriped(image: ArgbImage, a: PixelPoint, b: PixelPoint): Boolean = GLOW_SIDES.all { side ->
        val colors = beside(image, a, b, side) ?: return false
        val sorted = colors.sortedBy { (it shr 16 and 0xFF) + (it shr 8 and 0xFF) + (it and 0xFF) }
        val dark = sorted[STRIPE_SAMPLES / 5]
        val light = sorted[STRIPE_SAMPLES * 4 / 5]
        difference(dark, light) >= STRIPE_STEP &&
            colors.count { difference(it, dark) <= STRIPE_SPREAD || difference(it, light) <= STRIPE_SPREAD } >= STRIPE_SAMPLES * SHAPE_SHARE
    }

    /**
     * A free line that the dice allow: the color further out on the same side with some gold over it, more or less as it pulses.
     * The backdrop around the board changes slowly from place to place, so each point is compared with its own neighbor.
     */
    private fun isGlow(image: ArgbImage, a: PixelPoint, b: PixelPoint): Boolean = GLOW_SIDES.all { side ->
        val near = beside(image, a, b, side) ?: return false
        val far = beside(image, a, b, if (side < 0) -FAR else FAR) ?: return false
        near.indices.count { isGilded(near[it], far[it]) } >= STRIPE_SAMPLES * SHAPE_SHARE
    }

    /** [color] with 0 to 55 % of [GOLD] over it. */
    private fun isGilded(pixel: Int, color: Int): Boolean = (0..11).any { step ->
        fun mix(shift: Int) = (color shr shift and 0xFF).let { it + ((GOLD shr shift and 0xFF) - it) * step / 20 }
        distance(pixel, (mix(16) shl 16) or (mix(8) shl 8) or mix(0)) <= GLOW_TOLERANCE * GLOW_TOLERANCE
    }

    private fun difference(a: Int, b: Int): Int = abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) +
        abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) + abs((a and 0xFF) - (b and 0xFF))

    private class BoxReading(
        val owner: Player?, val unclear: Boolean, val blocked: Boolean = false, val plain: Boolean = false,
        val gift: Boolean = false, val shielded: Boolean = false,
    )

    /** Samples the central half of a box. */
    private fun readBox(image: ArgbImage, topLeft: PixelPoint, bottomRight: PixelPoint): BoxReading {
        var mine = 0
        var theirs = 0
        var blocked = 0
        var item = 0
        var plain = 0
        var wrapping = 0
        var ribbon = 0
        var shieldOfMine = 0
        var shieldOfTheirs = 0
        for (i in 0 until BOX_SAMPLES) for (j in 0 until BOX_SAMPLES) {
            val x = topLeft.x + (bottomRight.x - topLeft.x) * (0.25f + 0.5f * i / (BOX_SAMPLES - 1))
            val y = topLeft.y + (bottomRight.y - topLeft.y) * (0.25f + 0.5f * j / (BOX_SAMPLES - 1))
            val pixel = pixelAt(image, x.roundToInt(), y.roundToInt()) ?: continue
            if (matches(pixel, profile.itemColors)) item++
            if (isWrapping(pixel)) wrapping++
            if (isRibbon(pixel)) ribbon++
            if (isShieldOfMine(pixel)) shieldOfMine++
            if (isShieldOfTheirs(pixel)) shieldOfTheirs++
            if (matches(pixel, boxColors, THEME_TOLERANCE)) plain++
            if (matches(pixel, profile.meFillColors)) mine++
            else if (matches(pixel, profile.opponentFillColors)) theirs++
            else if (matches(pixel, profile.blockedFillColors)) blocked++
        }
        val total = (BOX_SAMPLES * BOX_SAMPLES).toDouble()
        val me = mine / total
        val them = theirs / total
        val noise = profile.ownerNoiseFraction
        return when {
            shieldOfMine / total >= SHIELD_FRACTION -> BoxReading(Player.ME, false, shielded = true)
            shieldOfTheirs / total >= SHIELD_FRACTION -> BoxReading(Player.OPPONENT, false, shielded = true)
            item / total >= ITEM_FRACTION && me < profile.ownerFraction && them < profile.ownerFraction ->
                BoxReading(
                    null, false, blocked = true,
                    gift = profile.giftBoxes && wrapping / total >= GIFT_FRACTION && ribbon / total >= GIFT_FRACTION,
                )
            me >= profile.ownerFraction && them <= noise -> BoxReading(Player.ME, false)
            them >= profile.ownerFraction && me <= noise -> BoxReading(Player.OPPONENT, false)
            else -> BoxReading(null, me > noise || them > noise, blocked / total >= 0.5, plain / total >= 0.6)
        }
    }

    /** The skull of the Mexico arena: pale bone around purple eyes. In 209 of 209 pictures of one it had 25 % and 12 %, no other box both. */
    private fun isSkull(image: ArgbImage, topLeft: PixelPoint, bottomRight: PixelPoint): Boolean {
        var bone = 0
        var eyes = 0
        for (i in 0 until SKULL_SAMPLES) for (j in 0 until SKULL_SAMPLES) {
            val x = topLeft.x + (bottomRight.x - topLeft.x) * (0.25f + 0.5f * i / (SKULL_SAMPLES - 1))
            val y = topLeft.y + (bottomRight.y - topLeft.y) * (0.2f + 0.6f * j / (SKULL_SAMPLES - 1))
            val pixel = pixelAt(image, x.roundToInt(), y.roundToInt()) ?: continue
            val (r, g, b) = Triple(pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF)
            if (minOf(r, g, b) >= 150 && maxOf(r, g, b) - minOf(r, g, b) <= 45) bone++
            if (b >= 70 && b - g >= 30 && b >= r && r - g >= 5 && r <= 150) eyes++
        }
        val total = SKULL_SAMPLES * SKULL_SAMPLES
        return bone * 5 >= total && eyes * 12 >= total
    }

    /** Blue paper with a pink ribbon. A beetle is blue too, but has no pink. */
    private fun isWrapping(pixel: Int): Boolean {
        val (r, g, b) = Triple(pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF)
        return b >= 100 && r <= b / 2 && g >= b / 2 && g <= b
    }

    private fun isRibbon(pixel: Int): Boolean {
        val (r, g, b) = Triple(pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF)
        return r >= 120 && g <= r / 2 && b >= r / 4 && b <= r * 3 / 4
    }

    /** The pale purple of the other player's box under a turtle's shield. A glow runs over it, so a part may be lighter. */
    private fun isShieldOfTheirs(pixel: Int): Boolean {
        val (r, g, b) = Triple(pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF)
        return r in 160..224 && b in 144..212 && g in 52..152 && r - g >= 48 && b - g >= 40
    }

    /** The same over the green of the bot's boxes. A box without a shield is a purer green, with blue below 60. */
    private fun isShieldOfMine(pixel: Int): Boolean {
        val (r, g, b) = Triple(pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF)
        return r in 50..165 && g in 185..255 && b in 95..175 && g - r >= 70 && g - b >= 60
    }

    /** A drawn line one step beyond the fitted lattice suggests that a row or column was not found. */
    private fun hasLinesOutside(
        image: ArgbImage,
        dots: List<List<PixelPoint>>,
        pitchX: Float,
        pitchY: Float,
        dotRadius: Float,
    ): Boolean {
        fun drawn(a: PixelPoint, b: PixelPoint) = readEdge(image, a, b, dotRadius) == EdgeReading.DRAWN
        for (row in dots) {
            val left = row.first()
            val right = row.last()
            if (drawn(PixelPoint(left.x - pitchX, left.y), left)) return true
            if (drawn(right, PixelPoint(right.x + pitchX, right.y))) return true
        }
        for (col in dots[0].indices) {
            val top = dots.first()[col]
            val bottom = dots.last()[col]
            if (drawn(PixelPoint(top.x, top.y - pitchY), top)) return true
            if (drawn(bottom, PixelPoint(bottom.x, bottom.y + pitchY))) return true
        }
        return false
    }

    private fun pixelAt(image: ArgbImage, x: Int, y: Int): Int? =
        if (x in 0 until image.width && y in 0 until image.height) image[x, y] else null

    private fun matches(pixel: Int, colors: List<Int>, tolerance: Int = profile.colorTolerance): Boolean {
        val limit = tolerance * tolerance
        return colors.any { distance(pixel, it) <= limit }
    }

    /** Squared RGB distance. */
    private fun distance(pixel: Int, color: Int): Int {
        val r = (pixel shr 16 and 0xFF) - (color shr 16 and 0xFF)
        val g = (pixel shr 8 and 0xFF) - (color shr 8 and 0xFF)
        val b = (pixel and 0xFF) - (color and 0xFF)
        return r * r + g * g + b * b
    }

    private companion object {
        const val SAMPLES = 21
        const val PULSING_TOLERANCE = 12
        const val BOX_SAMPLES = 9
        const val SKULL_SAMPLES = 12
        /** Dots are pale in every theme: no color channel is below this. */
        const val PALE = 160
        val CORNERS = floatArrayOf(0.17f, 0.83f)
        const val OUTSIDE = 0.17f
        const val THEME_TOLERANCE = 30
        const val MIN_THEME_SAMPLES = 4
        const val REMEMBER_CONFIDENCE = 0.85

        // Shape reading, in edge lengths from the center line and in summed RGB difference.
        const val NEAR = 0.065f
        const val FAR = 0.17f
        const val BAND_STEP = 45
        const val PLAIN_STEP = 30
        const val SHAPE_SHARE = 0.85

        /** Between the dashes in the middle of a free line and those at the edges of its glow. */
        val GLOW_SIDES = floatArrayOf(-0.075f, 0.075f)
        const val STRIPE_SAMPLES = 41

        /** Pictures, about a second. */
        const val PATIENCE = 6
        const val STRIPE_STEP = 60
        const val STRIPE_SPREAD = 30
        const val GLOW_TOLERANCE = 18
        const val GOLD = 0xCEA50F
        const val ITEM_FRACTION = 0.12
        const val GIFT_FRACTION = 0.2
        const val SHIELD_FRACTION = 0.75
        val KERNELS = intArrayOf(0, 3, 5, 7, 9, 11, 13, 17, 21, 27, 33, 41, 51)
    }
}
