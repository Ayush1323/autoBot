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

    /** Cards with an unknown effect must never be offered for use, such as the turtle at the opponent's first place. */
    @Test fun otherCardsAreNotRecognized() {
        assertEquals(listOf(null, null, PowerCard.BLUE_BULL), read(picture("multipliers-opponents-cards")).opponent.map { it.card })
    }

    @Test fun bullsAreToldApartByTheirColor() {
        assertEquals(listOf(PowerCard.ORANGE_BULL, null, null), read(picture("bull-ready")).opponent.map { it.card })
        assertEquals(listOf(PowerCard.PENGUIN, PowerCard.BLUE_BULL, null), read(picture("jungle-2x2-blink", "png")).opponent.map { it.card })
    }

    /** Three cards per player stand a little further apart. The masked man was not found there before. */
    @Test fun threeCardsAreFoundAtTheirPlaces() {
        val mine = read(picture("multipliers-my-turn")).own
        assertEquals(listOf(PowerCard.MASKED_MAN, PowerCard.ORANGE_BULL, PowerCard.PENGUIN), mine.map { it.card })
        assertEquals(103f, mine[0].center.x, 7f)
        val late = read(picture("multipliers-shields"))
        assertEquals(PowerCard.MASKED_MAN, late.own[0].card)
        assertEquals(List(5) { CardState.USED }, (late.own.drop(1) + late.opponent).map { it.state })
    }

    /**
     * In Mexico the first card stands at 103 to 105 and the soldier 32 pixels higher. Two matches were lost on 2026-12-28 with a
     * blue bull and a soldier that were ready but not recognized.
     */
    @Test fun theFirstOfThreeCardsIsFoundInMexico() {
        val soldier = read(picture("sums-soldier")).own
        assertEquals(listOf(PowerCard.SOLDIER, null, null), soldier.map { it.card })
        assertEquals(listOf(CardState.READY, CardState.USED, CardState.USED), soldier.map { it.state })
        assertEquals(103f, soldier[0].center.x, 7f)
        assertEquals(PowerCard.BLUE_BULL, read(picture("sums-blue-bull")).own[0].card)
    }

    /** Known only from its grey picture until then. */
    @Test fun archerIsRecognized() {
        assertEquals(listOf(PowerCard.MASKED_MAN, PowerCard.ARCHER, null), read(picture("your-turn-black", "png")).own.map { it.card })
        assertEquals(PowerCard.ARCHER, read(picture("purple-your-turn", "png")).own[0].card)
    }

    /** The match of 2026-12-29 at 19:11, where both foxes were used by hand. */
    @Test fun bothFoxesAreRecognizedUntilTheyAreUsed() {
        val before = read(picture("dice-foxes"))
        assertEquals(listOf(null, PowerCard.BLACK_FOX, PowerCard.ORANGE_FOX), before.own.map { it.card })
        assertEquals(List(4) { CardState.USED }, (before.own.take(1) + before.opponent).map { it.state })
        assertEquals(listOf(null, PowerCard.BLACK_FOX, null), read(picture("dice-fox-after")).own.map { it.card })
        assertEquals(List(3) { CardState.USED }, read(picture("dice-foxes-used")).own.map { it.state })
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
