package com.mindinventory.autobot.vision.classification

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** Runs on real screenshots from src/test/resources/fixtures, and is reported as skipped without them. */
class ScreenshotFixtureTest {
    private fun fixtures(): List<Pair<ScreenState, File>> {
        val root = File(javaClass.getResource("/fixtures")!!.toURI())
        return root.listFiles().orEmpty().filter { it.isDirectory }.flatMap { dir ->
            val state = ScreenState.valueOf(dir.name)
            dir.listFiles().orEmpty().filter { it.extension.equals("png", true) }.sorted().map { state to it }
        }
    }

    private fun load(file: File): ArgbImage {
        val image = requireNotNull(ImageIO.read(file)) { "Cannot read $file" }
        return ArgbImage(image.width, image.height, image.getRGB(0, 0, image.width, image.height, null, 0, image.width))
    }

    /** Each screenshot is classified using all the others as templates. */
    @Test fun leaveOneOut() {
        val all = fixtures()
        // The loading screen's artwork changes with seasonal themes, so each variant needs its own
        // template and one cannot be recognized from another.
        val testable = all.filter { (state, file) ->
            state != ScreenState.LOADING && all.any { it.first == state && it.second != file }
        }
        assumeTrue("SKIPPED: no state has two or more screenshots in resources/fixtures", testable.isNotEmpty())
        for ((state, file) in testable) {
            val templates = all.filter { it.second != file }.map { ScreenTemplate(it.first, load(it.second)) }
            val result = TemplateScreenClassifier(templates).classify(load(file))
            assertEquals(file.path, state, result.state)
        }
    }

    /** With one screenshot per state, checks at least that no two states look alike. */
    @Test fun statesAreDistinguishable() {
        val all = fixtures()
        assumeTrue("SKIPPED: no screenshots in resources/fixtures", all.isNotEmpty())
        val classifier = TemplateScreenClassifier(all.map { ScreenTemplate(it.first, load(it.second)) })
        for ((state, file) in all) {
            val result = classifier.classify(load(file))
            assertTrue("$file read as ${result.state}", result.state == state)
        }
    }
}
