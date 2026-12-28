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

    @Test fun blastsAFullCrossOfTheOpponentAtOnce() {
        assertEquals(CardPlay(PowerCard.SOLDIER, BoxId(2, 2), 10), advisor.advise(board(emptyList(), cross), both, 0))
    }

    @Test fun waitsForMoreEarlyInTheMatch() {
        assertNull(advisor.advise(board(cross.take(2), cross.drop(2)), both, 0))
        assertNull(advisor.advise(board(emptyList(), cross.take(1)), both, 0))
    }

    @Test fun savesTheCardWhenTheMatchIsWon() {
        assertNull(advisor.advise(board(emptyList(), cross), both, 25))
    }

    @Test fun usesWhatIsLeftBeforeItIsTooLate() {
        val state = board(rows(0..2), rows(3..4))
        val play = advisor.advise(state, listOf(PowerCard.MASKED_MAN), -5)!!
        assertEquals(PowerCard.MASKED_MAN, play.card)
        assertEquals(2, play.gain)
        assertEquals(Player.OPPONENT, state.owners[play.box])
        assertTrue(advisor.advise(state, both, -5)!!.gain >= 6)
    }

    @Test fun takesABoxWithAGiftEarly() {
        val state = board(emptyList(), cross.take(2), gifts = listOf(cross[1]))
        assertEquals(CardPlay(PowerCard.MASKED_MAN, cross[1], 6), advisor.advise(state, both, 0))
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

    /** With another board to come the card is kept for a better moment, unless that is needed. */
    @Test fun keepsAMiddlingChanceOnAnEarlierBoard() {
        val state = board(cross.take(2).drop(1), cross - cross[1]).copy(lastBoard = false)
        assertNull(advisor.advise(state, both, 5))
        assertEquals(8, advisor.advise(state, both, -9)?.gain)
    }

    @Test fun nothingWithoutACard() = assertNull(advisor.advise(board(emptyList(), cross), emptyList(), 0))

    @Test fun nothingWhenTheOpponentHasNoBoxes() = assertNull(advisor.advise(board(cross, emptyList()), both, -30))
}
