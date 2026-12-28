package com.mindinventory.autobot.vision.classification

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.ScreenClassification
import com.mindinventory.autobot.core.models.ScreenClassifier
import com.mindinventory.autobot.core.models.ScreenState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A rectangle in fractions of the image size, so it applies at any resolution. */
data class NormalizedRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(left in 0f..1f && right in 0f..1f && top in 0f..1f && bottom in 0f..1f && left < right && top < bottom) {
            "Bad rectangle $this"
        }
    }
}

/**
 * A reference picture of one screen state. Areas in [ignored] (for example the board contents or a
 * score) are not compared. Supply several templates per state to cover its variations.
 */
class ScreenTemplate(
    val state: ScreenState,
    val image: ArgbImage,
    val ignored: List<NormalizedRect> = emptyList(),
) {
    init {
        require(state != ScreenState.UNKNOWN) { "UNKNOWN cannot have a template" }
    }

    /** The same template reduced to the size that is actually compared; cheap to store as a PNG. */
    fun compact(): ScreenTemplate = ScreenTemplate(state, thumbnail(image), ignored)

    companion object {
        const val WIDTH = 36
        const val HEIGHT = 64

        /** Area-averaged [WIDTH] x [HEIGHT] copy of [image]. Aspect ratio is intentionally not kept. */
        fun thumbnail(image: ArgbImage): ArgbImage {
            val out = IntArray(WIDTH * HEIGHT)
            for (ty in 0 until HEIGHT) {
                val y0 = ty * image.height / HEIGHT
                val y1 = max(y0 + 1, (ty + 1) * image.height / HEIGHT)
                for (tx in 0 until WIDTH) {
                    val x0 = tx * image.width / WIDTH
                    val x1 = max(x0 + 1, (tx + 1) * image.width / WIDTH)
                    var r = 0L
                    var g = 0L
                    var b = 0L
                    for (y in y0 until y1) for (x in x0 until x1) {
                        val p = image[x, y]
                        r += p shr 16 and 0xFF
                        g += p shr 8 and 0xFF
                        b += p and 0xFF
                    }
                    val n = ((y1 - y0) * (x1 - x0)).toLong()
                    out[ty * WIDTH + tx] =
                        (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
                }
            }
            return ArgbImage(WIDTH, HEIGHT, out)
        }
    }
}

/**
 * Nearest-template screen recognition.
 *
 * The distance to a template is the larger of the mean color difference and a structural difference
 * (from gray level correlation), so a blank or unrelated screen of similar color does not match.
 * The result is UNKNOWN, with confidence at most 0.3, when there are no templates, the best distance
 * exceeds [maxDistance], or another state is nearly as close.
 */
class TemplateScreenClassifier(
    templates: List<ScreenTemplate>,
    private val maxDistance: Double = 0.12,
    /** Required gap to the next state, as a share of that state's distance. */
    private val minRelativeMargin: Double = 0.30,
    private val minAbsoluteMargin: Double = 0.004,
) : ScreenClassifier {

    private class Prepared(val state: ScreenState, val pixels: IntArray, val mask: BooleanArray)

    private val prepared = templates.map { template ->
        val w = ScreenTemplate.WIDTH
        val h = ScreenTemplate.HEIGHT
        val mask = BooleanArray(w * h) { i ->
            val x = (i % w + 0.5f) / w
            val y = (i / w + 0.5f) / h
            template.ignored.none { x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }
        }
        require(mask.count { it } >= w * h / 5) { "Template for ${template.state} ignores almost everything" }
        Prepared(template.state, ScreenTemplate.thumbnail(template.image).pixels, mask)
    }

    override fun classify(image: ArgbImage): ScreenClassification {
        if (prepared.isEmpty()) return ScreenClassification(ScreenState.UNKNOWN, 0.0)
        val pixels = ScreenTemplate.thumbnail(image).pixels
        val byState = prepared.groupBy { it.state }
            .map { (state, group) -> state to group.minOf { distance(pixels, it) } }
            .sortedBy { it.second }
        val (state, best) = byState[0]
        if (best > maxDistance) return unknown(0.3 * maxDistance / best)
        val runnerUp = byState.getOrNull(1)?.second
        if (runnerUp != null) {
            val gap = runnerUp - best
            if (gap < minAbsoluteMargin || gap < minRelativeMargin * runnerUp) return unknown(0.3)
        }
        return ScreenClassification(state, (1.0 - best / (2 * maxDistance)).coerceIn(0.0, 1.0))
    }

    private fun unknown(confidence: Double) =
        ScreenClassification(ScreenState.UNKNOWN, confidence.coerceIn(0.0, 0.3))

    private fun distance(pixels: IntArray, template: Prepared): Double {
        var difference = 0L
        var n = 0
        var sa = 0.0
        var sb = 0.0
        var saa = 0.0
        var sbb = 0.0
        var sab = 0.0
        for (i in pixels.indices) {
            if (!template.mask[i]) continue
            val p = pixels[i]
            val q = template.pixels[i]
            difference += abs((p shr 16 and 0xFF) - (q shr 16 and 0xFF)) +
                abs((p shr 8 and 0xFF) - (q shr 8 and 0xFF)) +
                abs((p and 0xFF) - (q and 0xFF))
            val a = gray(p)
            val b = gray(q)
            sa += a
            sb += b
            saa += a * a
            sbb += b * b
            sab += a * b
            n++
        }
        val color = difference / (n * 3 * 255.0)
        val deviationA = sqrt(max(0.0, saa / n - (sa / n) * (sa / n)))
        val deviationB = sqrt(max(0.0, sbb / n - (sb / n) * (sb / n)))
        val correlation = when {
            deviationA < FLAT && deviationB < FLAT -> 1.0
            deviationA < FLAT || deviationB < FLAT -> 0.0
            else -> min(1.0, (sab / n - (sa / n) * (sb / n)) / (deviationA * deviationB))
        }
        return max(color, (1.0 - correlation) * 0.5)
    }

    private fun gray(p: Int): Double =
        0.299 * (p shr 16 and 0xFF) + 0.587 * (p shr 8 and 0xFF) + 0.114 * (p and 0xFF)

    private companion object {
        const val FLAT = 2.0
    }
}
