package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardAdvisorTest {
    private val geometry = BoardGeometry(8, 6)
    private val advisor = CardAdvisor()
    private val both = listOf(PowerCard.SOLDIER, PowerCard.MASKED_MAN)
    private val cross = listOf(2 to 2, 1 to 2, 3 to 2, 2 to 1, 2 to 3).map { BoxId(it.first, it.second) }

    /** Complete boxes as given; nothing else is drawn. */
    private fun board(mine: Collection<BoxId>, theirs: Collection<BoxId>, gifts: List<BoxId> = emptyList()) = BoardState(
        geometry,
        (mine + theirs).flatMap(geometry::edgesOf).toSet(),
        mine.associateWith { Player.ME } + theirs.associateWith { Player.OPPONENT },
        specials = gifts.map { SpecialElement(SpecialType.GIFT, it) },
    )

    private fun rows(rows: IntRange) = geometry.allBoxes().filter { it.row in rows }

    /** Boxes of the player away from [cross], so that fewer than 20 are open. */
    private val far = rows(5..6) + (0..4).map { BoxId(0, it) }

    @Test fun blastsAFullCrossOfTheOpponentAtOnce() {
        assertEquals(CardPlay(PowerCard.SOLDIER, BoxId(2, 2), 10), advisor.advise(board(far, cross), both, -20))
    }

    /** Boxes pay the number of the dice there. A soldier or an archer has not been seen as an own card there. */
    @Test fun withDiceTheMaskedManTakesASix() {
        val theirs = cross.take(3)
        fun state(vararg numbers: Int) = board(emptyList(), theirs).copy(values = theirs.zip(numbers.toList()).toMap(), roll = 2)
        assertEquals(CardPlay(PowerCard.MASKED_MAN, theirs[1], 12), advisor.advise(state(5, 6, 1), PowerCard.entries, 0))
        assertNull("a six may still come", advisor.advise(state(5, 4, 1), listOf(PowerCard.MASKED_MAN), 0))
        assertNull("won anyway", advisor.advise(state(5, 6, 1), PowerCard.entries, 60))
        assertNull(advisor.advise(state(5, 6, 1), listOf(PowerCard.SOLDIER, PowerCard.ARCHER), -20))
    }

    /** 2026-12-29 at 19:10:45, by hand: the row with the most points was erased, the number on the dice stayed. */
    @Test fun withDiceABullErasesTheDearestRow() {
        val theirs = rows(2..4)
        val state = board(rows(5..6), theirs).let { s -> s.copy(values = s.owners.mapValues { if (it.key.row == 3) 5 else 1 }, roll = 3) }
        val play = advisor.advise(state, listOf(PowerCard.ORANGE_BULL), -20)!!
        assertEquals(PowerCard.ORANGE_BULL to 3, play.card to play.box.row)
        assertNull("only the shields would be lost", advisor.advise(state.copy(shielded = theirs.toSet()), listOf(PowerCard.ORANGE_BULL), -20))
    }

    @Test fun withDiceThePenguinWaitsForAHighNumber() {
        val target = BoxId(3, 3)
        val state = board(rows(0..2), rows(4..6)).let { it.copy(values = it.owners.mapValues { 3 }) }
        val lines = state.occupied + geometry.edgesOf(target)
        fun at(roll: Int) = advisor.advise(state.copy(occupied = lines - geometry.edgesOf(target).drop(2), roll = roll), listOf(PowerCard.PENGUIN), -10)
        assertNull(at(1))
        assertNull(at(4))
        assertEquals(PowerCard.PENGUIN, at(6)?.card)
    }

    /** Boxes in the way of a fox pay the number on the dice each. */
    @Test fun withDiceAFoxTakesAWholeColumnForAHighNumber() {
        val mine = rows(0..1)
        val theirs = geometry.allBoxes().filter { it.row > 1 && it.col !in 1..2 }
        val state = board(mine, theirs).let { it.copy(values = it.owners.mapValues { 3 }) }
        fun at(roll: Int, vararg cards: PowerCard) = advisor.advise(state.copy(roll = roll), cards.toList(), -20)
        val play = at(6, PowerCard.BLACK_FOX, PowerCard.ORANGE_FOX)!!
        assertEquals("the orange one has no box to start from", PowerCard.BLACK_FOX, play.card)
        assertEquals(1, play.box.row)
        assertTrue("$play", play.box.col in 1..2 && play.gain > 10)
        assertNull("a higher number may still come", at(1, PowerCard.BLACK_FOX))
        assertNull(at(6, PowerCard.ORANGE_FOX))
    }

    @Test fun everyCardWaitsWhileMostBoxesAreOpen() {
        assertNull(advisor.advise(board(emptyList(), cross), PowerCard.entries, -20))
    }

    @Test fun waitsForMoreEarlyInTheMatch() {
        assertNull(advisor.advise(board(cross.take(2), cross.drop(2)), both, 0))
        assertNull(advisor.advise(board(emptyList(), cross.take(1)), both, 0))
    }

    @Test fun savesTheCardWhenTheMatchIsWon() {
        assertNull(advisor.advise(board(far, cross), both, 5))
    }

    @Test fun usesWhatIsLeftBeforeItIsTooLate() {
        val state = board(rows(0..2), rows(3..4))
        val play = advisor.advise(state, listOf(PowerCard.MASKED_MAN), -5)!!
        assertEquals(PowerCard.MASKED_MAN, play.card)
        assertEquals(2, play.gain)
        assertEquals(Player.OPPONENT, state.owners[play.box])
        assertTrue(advisor.advise(state, both, -5)!!.gain >= 6)
    }

    @Test fun takesABoxWithAGiftAtOnce() {
        val state = board(far, cross.take(2), gifts = listOf(cross[1]))
        assertEquals(CardPlay(PowerCard.MASKED_MAN, cross[1], 6), advisor.advise(state, both, -20))
    }

    /**
     * A match lost 17-28 on 2026-12-25 with the soldier unused: the last turn before the opponent took the rest.
     * Letters are owners, dots are open boxes.
     */
    @Test fun usesTheSoldierWhenLosingTheLastBoard() {
        val g = BoardGeometry(6, 6)
        val lines = "111111111111011110111101110011" + "111111111000111111111111001111"
        val rows = listOf("MOOOM", "MO...", "OO.OO", "OO.OO", "...OO")
        val state = BoardState(
            g, g.allEdges().filterIndexed { i, _ -> lines[i] == '1' }.toSet(),
            g.allBoxes().filter { rows[it.row][it.col] != '.' }
                .associateWith { if (rows[it.row][it.col] == 'M') Player.ME else Player.OPPONENT },
            headStart = 8,
        )
        assertTrue(state.owners.keys.all { b -> g.edgesOf(b).all { it in state.occupied } })
        assertEquals(8, advisor.advise(state, listOf(PowerCard.SOLDIER), -8)?.gain)
    }

    /** On the disco board the masked man takes the dearest box, and at once only one of the dearest kind. */
    @Test fun boxesWithPointsAreChosenByTheirPoints() {
        val points = geometry.allBoxes().associateWith { 2 } + mapOf(cross[0] to -1, cross[1] to 4, BoxId(6, 4) to 4)
        val state = board(far, cross).copy(values = points)
        assertEquals(CardPlay(PowerCard.MASKED_MAN, cross[1], 8), advisor.advise(state, listOf(PowerCard.MASKED_MAN), -40))
        // Boxes of -1, 4, 2, 2 and 2 points are lost by the other player and won back.
        assertEquals(CardPlay(PowerCard.SOLDIER, cross[0], 18), advisor.advise(state, listOf(PowerCard.SOLDIER), -40))
        val onlyBad = board(far, cross.take(1)).copy(values = points)
        assertNull(advisor.advise(onlyBad, both, -30))
    }

    /** With another board to come the card is kept for a better moment, unless that is needed. */
    @Test fun keepsAMiddlingChanceOnAnEarlierBoard() {
        val state = board(cross.take(2).drop(1), cross - cross[1]).copy(lastBoard = false)
        assertNull(advisor.advise(state, both, 5))
        assertEquals(8, advisor.advise(state, both, -9)?.gain)
    }

    /** The archer opens the line between the two dearest neighbors, which are then won back together. */
    @Test fun archerShootsTheLineBetweenTheDearestBoxes() {
        val points = geometry.allBoxes().associateWith { 1 } + mapOf(cross[0] to 6, cross[3] to 9, cross[2] to 3)
        val state = board(far, cross).copy(values = points)
        assertEquals(CardPlay(PowerCard.ARCHER, BoxId(2, 1), 30, v(2, 2)), advisor.advise(state, listOf(PowerCard.ARCHER), -40))
    }

    @Test fun shieldedBoxesAreLeftAlone() {
        val state = board(far, cross).copy(shielded = cross.toSet())
        // The penguin and the foxes close open boxes only.
        val closing = setOf(PowerCard.PENGUIN, PowerCard.BLACK_FOX, PowerCard.ORANGE_FOX)
        assertNull(advisor.advise(state, PowerCard.entries - closing, -40))
    }

    /** One chain of eleven boxes is left and the player has to open it, unless the penguin takes it. */
    @Test fun penguinTakesTheChainThatWouldBeLost() {
        val passages = (0..3).map { v(3, it + 1) } + h(4, 4) + (0..3).map { v(4, it + 1) } + h(5, 0)
        val lines = geometry.allEdges().toSet() - passages.toSet() - v(3, 0) - v(5, 0)
        val done = geometry.allBoxes().filter { b -> geometry.edgesOf(b).all { it in lines } }
        val state = BoardState(geometry, lines, done.associateWith { if (it.row < 3) Player.ME else Player.OPPONENT })
        val play = advisor.advise(state, listOf(PowerCard.PENGUIN), -11)!!
        assertEquals(PowerCard.PENGUIN, play.card)
        assertEquals("all eleven boxes instead of none", 22, play.gain)
        assertEquals(2, geometry.edgesOf(play.box).count { it !in state.occupied })
    }

    /** The bull runs through the row in which the opponent has most, and only if that helps in the end. */
    @Test fun bullRunsWhereTheOpponentHasMost() {
        val state = board(rows(0..2) + BoxId(6, 0), rows(3..4)).let { s ->
            s.copy(values = geometry.allBoxes().associateWith { if (it.row == 4) 9 else 1 })
        }
        val play = advisor.advise(state, listOf(PowerCard.ORANGE_BULL), -20)!!
        assertEquals(PowerCard.ORANGE_BULL, play.card)
        assertEquals(4, play.box.row)
        assertTrue("${play.gain}", play.gain > 0)
    }

    @Test fun nothingWithoutACard() = assertNull(advisor.advise(board(emptyList(), cross), emptyList(), 0))

    @Test fun nothingWhenTheOpponentHasNoBoxes() = assertNull(advisor.advise(board(cross, emptyList()), both, -30))
}
