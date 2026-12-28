package com.mindinventory.autobot.vision.classification

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TemplateScreenClassifierTest {
    /** Rectangles given in fractions of the image, so one layout can be drawn at any resolution. */
    private fun draw(w: Int, h: Int, background: Int, vararg shapes: Pair<NormalizedRect, Int>): ArgbImage {
        val pixels = IntArray(w * h) { background or (0xFF shl 24) }
        for ((r, color) in shapes) {
            for (y in (r.top * h).toInt() until (r.bottom * h).toInt()) {
                for (x in (r.left * w).toInt() until (r.right * w).toInt()) pixels[y * w + x] = color or (0xFF shl 24)
            }
        }
        return ArgbImage(w, h, pixels)
    }

    private fun rect(l: Float, t: Float, r: Float, b: Float) = NormalizedRect(l, t, r, b)

    private fun home(w: Int = 360, h: Int = 640) = draw(
        w, h, 0x204080,
        rect(0.2f, 0.2f, 0.8f, 0.35f) to 0xFFFFFF,
        rect(0.3f, 0.6f, 0.7f, 0.7f) to 0x40C040,
    )

    private fun loading(w: Int = 360, h: Int = 640) =
        draw(w, h, 0x101010, rect(0.1f, 0.8f, 0.9f, 0.85f) to 0xE0E0E0)

    private val boardArea = rect(0.1f, 0.25f, 0.9f, 0.8f)

    private fun turn(mine: Boolean, content: Int = 0, w: Int = 360, h: Int = 640): ArgbImage {
        val random = Random(content)
        val pieces = List(12) {
            val x = 0.15f + random.nextInt(6) * 0.1f
            val y = 0.3f + random.nextInt(8) * 0.05f
            rect(x, y, x + 0.1f, y + 0.03f) to 0x303030
        }
        val indicator = if (mine) rect(0.05f, 0.05f, 0.45f, 0.15f) else rect(0.55f, 0.05f, 0.95f, 0.15f)
        return draw(w, h, 0xF0F0F0, indicator to 0x2060D0, *pieces.toTypedArray())
    }

    private val templates = listOf(
        ScreenTemplate(ScreenState.HOME, home()),
        ScreenTemplate(ScreenState.LOADING, loading()),
        ScreenTemplate(ScreenState.PLAYER_TURN, turn(true), listOf(boardArea)),
        ScreenTemplate(ScreenState.OPPONENT_TURN, turn(false), listOf(boardArea)),
    )
    private val classifier = TemplateScreenClassifier(templates)

    private fun assertState(expected: ScreenState, image: ArgbImage) {
        val result = classifier.classify(image)
        assertEquals(expected, result.state)
        if (expected == ScreenState.UNKNOWN) assertTrue(result.confidence <= 0.3)
        else assertTrue("confidence ${result.confidence}", result.confidence > 0.8)
    }

    @Test fun recognizesScreensAtOtherResolutions() {
        assertState(ScreenState.HOME, home(1080, 2400))
        assertState(ScreenState.LOADING, loading(720, 1280))
    }

    @Test fun maskedBoardContentsStillMatch() {
        assertState(ScreenState.PLAYER_TURN, turn(true, content = 42, w = 720, h = 1280))
        assertState(ScreenState.OPPONENT_TURN, turn(false, content = 7))
    }

    @Test fun noTemplatesIsUnknown() {
        val result = TemplateScreenClassifier(emptyList()).classify(home())
        assertEquals(ScreenState.UNKNOWN, result.state)
        assertEquals(0.0, result.confidence, 0.0)
    }

    @Test fun unrelatedScreensAreUnknown() {
        assertState(ScreenState.UNKNOWN, draw(360, 640, 0x804020, rect(0f, 0f, 0.5f, 1f) to 0x20C0C0))
        // Same background color as a template but none of its structure.
        assertState(ScreenState.UNKNOWN, draw(360, 640, 0x204080))
        assertState(ScreenState.UNKNOWN, draw(360, 640, 0xF0F0F0))
    }

    @Test fun dimmedScreenIsUnknown() {
        val source = home()
        val dimmed = IntArray(source.pixels.size) { (source.pixels[it] shr 1 and 0x7F7F7F) or (0xFF shl 24) }
        assertState(ScreenState.UNKNOWN, ArgbImage(source.width, source.height, dimmed))
    }

    @Test fun tooSmallMarginIsUnknown() {
        val ambiguous = TemplateScreenClassifier(
            listOf(ScreenTemplate(ScreenState.HOME, home()), ScreenTemplate(ScreenState.MATCH_RESULT, home())),
        )
        assertEquals(ScreenState.UNKNOWN, ambiguous.classify(home()).state)
    }

    @Test fun compactTemplatesBehaveTheSame() {
        val compact = TemplateScreenClassifier(templates.map { it.compact() })
        assertEquals(ScreenState.HOME, compact.classify(home(1080, 2400)).state)
        assertEquals(ScreenTemplate.WIDTH, templates[0].compact().image.width)
    }
}
