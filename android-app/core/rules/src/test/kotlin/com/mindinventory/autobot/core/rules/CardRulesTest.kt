package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardRulesTest {
    private val geometry = BoardGeometry(8, 6)
    private fun boxes(player: Player, vararg at: Pair<Int, Int>) = at.associate { (r, c) -> BoxId(r, c) to player }

    /** Lines as noted in the phone's log, edge by edge. */
    private fun board(lines: String, owners: Map<BoxId, Player>, toMove: Player) =
        BoardState(geometry, lines.indices.filter { lines[it] == '1' }.map(geometry::edgeAt).toSet(), owners, toMove)

    /** 2026-12-25 13:45: the opponent used the soldier on box (5,3); the score went from 6-4 to 3-3. */
    private val before = board(
        "0010101000010001011001001011111011111011110110111111101011010101111011101111110111",
        boxes(Player.ME, 1 to 1, 5 to 2, 5 to 3, 6 to 0, 6 to 3, 6 to 4) + boxes(Player.OPPONENT, 4 to 1, 4 to 4, 5 to 4),
        Player.OPPONENT,
    )

    @Test fun soldierDoesWhatWasRecorded() {
        val after = board(
            "0010101000010001011001001011011010111011110110111111101011010101111011101001110111",
            boxes(Player.ME, 1 to 1, 6 to 0, 6 to 4) + boxes(Player.OPPONENT, 4 to 1, 4 to 4),
            Player.OPPONENT,
        )
        assertEquals(after, CardRules.blast(before, BoxId(5, 3)))
    }

    /** The opponent then won back all four boxes within the same turn: 3 lost by us, 3 more for them. */
    @Test fun gainOfTheRecordedBlast() = assertEquals(6, CardRules.blastGain(before, BoxId(5, 3)))

    @Test fun gainIsWhatDrawingTheLinesAgainBrings() {
        var state = CardRules.blast(before, BoxId(5, 3))
        fun lead(s: BoardState) = s.score(Player.OPPONENT) - s.score(Player.ME)
        while (true) {
            val win = Rules.legalMoves(state).firstOrNull { Rules.apply(state, it).extraTurn } ?: break
            state = Rules.apply(state, win).state
        }
        assertEquals(before.occupied, state.occupied)
        assertEquals(Player.OPPONENT, state.toMove)
        assertEquals(6, lead(state) - lead(before))
    }

    @Test fun noGainWhereTheTurnWouldBeLost() {
        // Box (1,1) stands alone: nothing around it is complete.
        assertNull(CardRules.blastGain(before, BoxId(1, 1)))
        assertNull(CardRules.blastGain(before, BoxId(0, 0)))
    }

    @Test fun maskedManTurnsOneBox() {
        val after = CardRules.steal(before, BoxId(6, 0))
        assertEquals(Player.OPPONENT, after.owners[BoxId(6, 0)])
        assertEquals(before.occupied, after.occupied)
        assertEquals(before.toMove, after.toMove)
    }

    @Test(expected = IllegalArgumentException::class)
    fun maskedManCannotTakeAnOwnBox() {
        CardRules.steal(before, BoxId(4, 1))
    }

    @Test fun giftsCountMore() {
        val state = before.copy(specials = listOf(SpecialElement(SpecialType.GIFT, BoxId(4, 4))))
        assertEquals(5, state.score(Player.OPPONENT))
        assertEquals(6, state.score(Player.ME))
    }
}
