package com.mindinventory.autobot.vision.classification

import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.CardState
import com.mindinventory.autobot.core.models.PowerCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Pictures taken during real matches. */
class ColorCardReaderTest {
    private val root = File(javaClass.getResource("/phone")!!.toURI())
    private fun picture(name: String, type: String = "jpg") = ImageIO.read(File(root, "$name.$type"))
    private fun read(i: BufferedImage) =
        ColorCardReader().read(ArgbImage(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width)))

    @Test fun soldierIsReadyOnMyTurn() {
        val table = read(picture("gifts-soldier-ready"))
        assertEquals(listOf(PowerCard.SOLDIER, null, null), table.own.map { it.card })
        assertEquals(CardState.READY, table.own[0].state)
        assertEquals(113f, table.own[0].center.x, 1f)
        assertEquals(785f, table.own[0].center.y, 1f)
        assertEquals(CardState.USED, table.opponent[0].state)
    }

    @Test fun cardsAreNotReadyOnTheOtherTurn() {
        val table = read(picture("gifts-soldier-used"))
        assertEquals(CardState.WAITING, table.own[0].state)
        assertTrue(table.own.none { it.card != null })
        assertEquals(CardState.USED, table.opponent[0].state)
    }

    @Test fun opponentsCardTurnsGreyWhenUsed() {
        assertEquals(PowerCard.SOLDIER, read(picture("soldier-before")).opponent[0].card)
        assertEquals(CardState.USED, read(picture("soldier-after")).opponent[0].state)
    }

    @Test fun maskedManIsReady() {
        val table = read(picture("mask-ready"))
        assertEquals(listOf(PowerCard.MASKED_MAN, null, null), table.own.map { it.card })
    }

    /** The opponent has a used masked man and a phoenix, which the bot does not use. */
    @Test fun cardsOfTheJungleMatchAreRead() {
        val table = read(picture("jungle-5x5", "png"))
        assertEquals(listOf(PowerCard.SOLDIER, null, null), table.own.map { it.card })
        assertEquals(CardState.READY, table.own[0].state)
        assertEquals(CardState.USED, table.opponent[0].state)
        assertTrue(table.opponent.all { it.card == null })
    }

    @Test fun phoenixOfTheOpponentIsRecognized() {
        assertEquals(listOf(PowerCard.PHOENIX, PowerCard.PENGUIN, null), read(picture("phoenix-ready")).opponent.map { it.card })
        assertEquals(listOf(null, PowerCard.PENGUIN, null), read(picture("penguin-ready")).opponent.map { it.card })
    }

    /** The penguin is nearly grey itself. */
    @Test fun aDimmedPenguinIsNotUsed() {
        assertEquals(CardState.WAITING, read(picture("penguin-dimmed")).opponent[1].state)
        assertEquals(PowerCard.SOLDIER, read(picture("penguin-dimmed")).own[0].card)
    }

    /** Cards with an unknown effect must never be offered for use. */
    @Test fun otherCardsAreNotRecognized() {
        assertTrue(read(picture("bull-ready")).opponent.all { it.card == null })
    }

    /** A card rises when it becomes ready, and can be captured on its way up. */
    @Test fun raisedCardsAreRecognized() {
        for ((name, card) in listOf("gifts-soldier-ready" to PowerCard.SOLDIER, "mask-ready" to PowerCard.MASKED_MAN)) {
            for (raised in 0..18 step 3) {
                val from = picture(name)
                val moved = BufferedImage(from.width, from.height, BufferedImage.TYPE_INT_RGB)
                moved.createGraphics().drawImage(from, 0, -raised, null)
                assertEquals("$name $raised", card, read(moved).own[0].card)
            }
        }
    }

    @Test fun otherScreenSizesWork() {
        val from = picture("gifts-soldier-ready")
        val small = BufferedImage(720, 1600, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(from, 0, 0, 720, 1600, null)
        }
        assertEquals(PowerCard.SOLDIER, read(small).own[0].card)
    }
}
