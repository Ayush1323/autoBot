package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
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

    @Test fun gainIsWhatDrawingTheLinesAgainBrings() = drawAgain(before, 6)

    /** Boxes (5,2), (5,3) and (6,3) of the other player and one of our own, (5,4), which pays its points again. */
    @Test fun gainCountsThePointsOfTheBoxes() {
        val points = mapOf(BoxId(5, 2) to 4, BoxId(5, 3) to 3, BoxId(6, 3) to -1, BoxId(5, 4) to 2)
        val state = before.copy(values = points)
        assertEquals(12, CardRules.blastGain(state, BoxId(5, 3)))
        drawAgain(state, 12)
    }

    private fun drawAgain(before: BoardState, gain: Int) {
        var state = CardRules.blast(before, BoxId(5, 3))
        fun lead(s: BoardState) = s.score(Player.OPPONENT) - s.score(Player.ME)
        while (true) {
            val win = Rules.legalMoves(state).firstOrNull { Rules.apply(state, it).extraTurn } ?: break
            state = Rules.apply(state, win).state
        }
        assertEquals(before.occupied, state.occupied)
        assertEquals(Player.OPPONENT, state.toMove)
        assertEquals(gain, lead(state) - lead(before))
    }

    @Test fun noGainWhereTheTurnWouldBeLost() {
        // Box (1,1) stands alone: nothing around it is complete.
        assertNull(CardRules.blastGain(before, BoxId(1, 1)))
        assertNull(CardRules.blastGain(before, BoxId(0, 0)))
    }

    /**
     * 2026-12-28 17:58:46, the bot's own bull: nothing but the card was tapped, and it ran through row 1, where the opponent had
     * 14 points. Rows 0 to 5 had 8, 14, 11, 8, 8 and 3. Afterwards the score was 0-44 instead of 0-58.
     */
    @Test fun aBullRunsWhereTheOtherPlayerHasMostPoints() {
        val rows = listOf(1, 3, 2, 1, 3, 2, 1)
        val cols = listOf(2, 2, 1, 1, 3)
        val theirs = (0..3).flatMap { r -> (2..4).map { BoxId(r, it) } } + BoxId(4, 2) + BoxId(4, 3) + BoxId(5, 2)
        val state = BoardState(
            geometry, theirs.flatMap(geometry::edgesOf).toSet(), theirs.associateWith { Player.OPPONENT },
            values = geometry.allBoxes().associateWith { rows[it.row] + cols[it.col] },
        )
        assertEquals(1, CardRules.bullTarget(state, PowerCard.ORANGE_BULL)!!.row)
        // As on 2026-12-28 at 18:07:56: rows with more points, but shields on them, were left alone.
        val shielded = state.copy(shielded = theirs.filter { it.row in 1..2 }.toSet())
        assertEquals(BoxId(0, 2).row, CardRules.bullTarget(shielded.copy(values = state.values + (BoxId(0, 2) to 3)), PowerCard.ORANGE_BULL)!!.row)
        val after = CardRules.erase(state, CardRules.bullLines(state, PowerCard.ORANGE_BULL, BoxId(1, 2)))
        assertEquals(14, state.score(Player.OPPONENT) - after.score(Player.OPPONENT))
        assertNull(CardRules.bullTarget(state.copy(toMove = Player.OPPONENT), PowerCard.ORANGE_BULL))
    }

    /** 2026-12-28 14:20:54: an orange bull ran through row 2; all six upright lines were gone and five boxes had no owner. */
    @Test fun orangeBullErasesTheUprightLinesOfARow() {
        val full = BoardState(geometry, geometry.allEdges().toSet(), geometry.allBoxes().associateWith { Player.ME }, Player.OPPONENT)
        val lines = CardRules.bullLines(full, PowerCard.ORANGE_BULL, BoxId(2, 3))
        assertEquals((0..5).map { Edge(Orientation.VERTICAL, 2, it) }.toSet(), lines)
        val after = CardRules.erase(full, lines)
        assertEquals(geometry.allBoxes().filter { it.row != 2 }.toSet(), after.owners.keys)
        assertEquals(Player.OPPONENT, after.toMove)
    }

    /** 2026-12-28 14:22:25: a blue bull did the same to the level lines of column 1. */
    @Test fun blueBullErasesTheLevelLinesOfAColumn() {
        val lines = CardRules.bullLines(before, PowerCard.BLUE_BULL, BoxId(5, 1))
        assertEquals((0..7).map { Edge(Orientation.HORIZONTAL, it, 1) }.toSet(), lines)
    }

    /** 2026-12-28 14:02:07: the archer erased line H3,4 between two boxes of the opponent, 12-8 to 12-6; drawing it again made 14-6. */
    @Test fun archerWinsTheTwoBoxesBesideALine() {
        val line = Edge(Orientation.HORIZONTAL, 3, 4)
        val two = listOf(BoxId(2, 4), BoxId(3, 4))
        val state = BoardState(geometry, two.flatMap(geometry::edgesOf).toSet(), two.associateWith { Player.OPPONENT })
        assertEquals(4, CardRules.shotGain(state, line))
        val after = CardRules.erase(state, setOf(line))
        assertEquals(emptyMap<BoxId, Player>(), after.owners)
        val again = Rules.apply(after, line)
        assertEquals(true, again.extraTurn)
        assertEquals(two.associateWith { Player.ME }, again.state.owners)
        assertNull("nothing complete beside it", CardRules.shotGain(state, Edge(Orientation.HORIZONTAL, 6, 0)))
        assertNull("shielded", CardRules.shotGain(state.copy(shielded = setOf(two[0])), line))
    }

    /**
     * 2026-12-28 18:52:04: the bot tapped line V4,2 (10 points beside it), but the game erased H4,2 with 11, and the score went from
     * 6-63 to 6-52. At 18:06:56 it left two lines with 11 alone because of a shield and took one with 10.
     */
    @Test fun theArcherShootsWhereTheOtherPlayerHasMostPoints() {
        val rows = listOf(1, 2, 3, 2, 3, 2, 1)
        val cols = listOf(2, 1, 3, 2, 1)
        val mine = setOf(BoxId(0, 2), BoxId(0, 3))
        val theirs = setOf(BoxId(0, 0), BoxId(1, 0), BoxId(1, 3), BoxId(1, 4), BoxId(2, 0), BoxId(2, 1), BoxId(6, 1)) +
            (3..5).flatMap { r -> (0..2).map { BoxId(r, it) } }
        val state = BoardState(
            geometry, (mine + theirs).flatMap(geometry::edgesOf).toSet(),
            mine.associateWith { Player.ME } + theirs.associateWith { Player.OPPONENT },
            values = geometry.allBoxes().associateWith { rows[it.row] + cols[it.col] },
        )
        val line = Edge(Orientation.HORIZONTAL, 4, 2)
        assertEquals(line, CardRules.archerTarget(state))
        assertEquals(11, state.score(Player.OPPONENT) - CardRules.erase(state, setOf(line)).score(Player.OPPONENT))
        assertEquals(Edge(Orientation.HORIZONTAL, 4, 0), CardRules.archerTarget(state.copy(shielded = setOf(BoxId(4, 2), BoxId(2, 0)))))
        assertNull(CardRules.archerTarget(BoardState(geometry)))
    }

    @Test fun penguinCompletesABoxAndKeepsTheTurn() {
        val box = BoxId(3, 3)
        val state = BoardState(geometry, geometry.edgesOf(box).take(2).toSet())
        val after = CardRules.deliver(state, box)
        assertEquals(mapOf(box to Player.ME), after.owners)
        assertEquals(Player.ME, after.toMove)
        assertEquals(4, after.occupied.size)
    }

    /** 2026-12-29 at 19:11 in the Las Vegas arena: first the orange fox from box (4,2), 50 to 58, then the black one from (4,4), to 70. */
    @Test fun foxesDoWhatWasRecorded() {
        val mine = listOf(1 to 0, 1 to 4, 2 to 0, 2 to 1, 3 to 0, 3 to 1, 4 to 1, 4 to 2, 5 to 0, 5 to 1, 5 to 2, 6 to 1, 6 to 2, 6 to 3)
        val theirs = (0..4).map { 0 to it } + (1..3).map { 1 to it } + (2..4).map { 2 to it } + listOf(3 to 2, 3 to 3, 4 to 0, 6 to 0)
        val open = board(
            "1111111111111111111111110111011111011110111111111111111111111110111101111101111111",
            boxes(Player.ME, *mine.toTypedArray()) + boxes(Player.OPPONENT, *theirs.toTypedArray()), Player.ME,
        )
        fun starts(card: PowerCard, state: BoardState) = geometry.allBoxes().filter { CardRules.foxBoxes(state, card, it).isNotEmpty() }
        // "No valid box to use this power-up": it does not run up, though the box above (6,3) is open.
        assertEquals(emptyList<BoxId>(), starts(PowerCard.BLACK_FOX, open))
        // The three boxes that the game lit up under "Pick a box".
        assertEquals(listOf(BoxId(4, 2), BoxId(5, 2), BoxId(6, 3)), starts(PowerCard.ORANGE_FOX, open))

        val first = CardRules.run(open, PowerCard.ORANGE_FOX, BoxId(4, 2))
        assertEquals(board("1111111111111111111111111111111111011110111111111111111111111110111111111101111111", first.owners, Player.ME), first)
        assertEquals(boxes(Player.ME, 4 to 3, 4 to 4), first.owners - open.owners.keys)

        assertEquals(listOf(BoxId(5, 4), BoxId(6, 4)), CardRules.foxBoxes(first, PowerCard.BLACK_FOX, BoxId(4, 4)))
        val second = CardRules.run(first, PowerCard.BLACK_FOX, BoxId(4, 4))
        assertEquals(board("1111111111111111111111111111111111111111111111111111111111111110111111111111111111", second.owners, Player.ME), second)
        assertEquals("(5,3) was completed beside the way", boxes(Player.ME, 5 to 3, 5 to 4, 6 to 4), second.owners - first.owners.keys)
    }

    /** 2026-12-29 at 18:48:28: the opponent's black fox started at (0,2) and closed a box behind three of its own too, 24 to 27. */
    @Test fun aFoxRunsPastBoxesOfItsPlayer() {
        val state = board(
            "1011111111010001111111110111111111010110001111011110011010111110111110111110110001",
            boxes(Player.OPPONENT, 0 to 2, 3 to 2, 4 to 2, 5 to 2, 5 to 3) + boxes(
                Player.ME, 0 to 3, 0 to 4, 1 to 1, 2 to 1, 3 to 0, 3 to 1, 3 to 3, 4 to 0, 4 to 1, 4 to 3, 5 to 0, 5 to 1, 6 to 0,
            ),
            Player.OPPONENT,
        )
        val after = CardRules.run(state, PowerCard.BLACK_FOX, BoxId(0, 2))
        assertEquals(boxes(Player.OPPONENT, 1 to 2, 2 to 2, 6 to 2), after.owners - state.owners.keys)
        assertEquals(board("1011111111011001111111110111111111010110001111011110011110111110111110111110111101", after.owners, Player.OPPONENT), after)
        assertEquals("not counted behind a box of the other player", listOf(BoxId(1, 2), BoxId(2, 2)),
            CardRules.foxBoxes(state.copy(owners = state.owners + (BoxId(4, 2) to Player.ME)), PowerCard.BLACK_FOX, BoxId(0, 2)))
        assertEquals(emptyList<BoxId>(), CardRules.foxBoxes(state.copy(shielded = setOf(BoxId(0, 2))), PowerCard.BLACK_FOX, BoxId(0, 2)))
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
