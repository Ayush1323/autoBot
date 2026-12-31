package com.mindinventory.autobot.vision.classification

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class ColorScreenClassifierTest {
    private val root = File(javaClass.getResource("/fixtures")!!.toURI())
    private fun load(name: String): ArgbImage {
        val i = ImageIO.read(File(root, name))
        return ArgbImage(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width))
    }
    private fun read(image: ArgbImage) = ColorScreenClassifier().classify(image).state

    @Test fun realScreenshots() {
        val expected = mapOf(
            "OPPONENT_TURN" to ScreenState.OPPONENT_TURN,
            "MATCH_RESULT" to ScreenState.MATCH_RESULT,
            "HOME" to ScreenState.UNKNOWN,
            "LOADING" to ScreenState.UNKNOWN,
            "SPLASH" to ScreenState.UNKNOWN,
            "POWER_UP_SELECTION" to ScreenState.UNKNOWN,
            "MATCH_BOARD" to ScreenState.UNKNOWN,
        )
        for ((folder, state) in expected) {
            for (file in File(root, folder).listFiles().orEmpty()) {
                assertEquals(file.path, state, read(load("$folder/${file.name}")))
            }
        }
    }

    @Test fun greenBannerIsPlayersTurn() {
        assertEquals(ScreenState.PLAYER_TURN, read(load("../phone/your-turn-black.png")))
    }

    /** The banner drains as the turn timer runs; it is still the player's turn. */
    /** The opponent's timer runs down from the left there. */
    @Test fun turnsOfTheLasVegasArena() {
        assertEquals(ScreenState.OPPONENT_TURN, read(load("../phone/dice-opponent.jpg")))
        for (name in listOf("dice-1", "dice-5", "dice-rolling")) {
            assertEquals(name, ScreenState.PLAYER_TURN, read(load("../phone/$name.jpg")))
        }
    }

    @Test fun drainedTimerIsStillPlayersTurn() {
        val image = load("../phone/your-turn-timer-low.png")
        assertEquals(ScreenState.PLAYER_TURN, read(image))
    }
}
