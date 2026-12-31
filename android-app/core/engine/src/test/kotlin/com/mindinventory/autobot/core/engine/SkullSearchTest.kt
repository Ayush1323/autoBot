package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
import com.mindinventory.autobot.core.rules.Rules
import com.mindinventory.autobot.core.rules.SkullRules
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkullSearchTest {
    private val geometry = BoardGeometry(8, 6)

    private fun skullAt(vararg boxes: BoxId) = boxes.map { SpecialElement(SpecialType.SKULL, it) }

    /** Every line but [v] (3, 5): closing box (3, 4) with its skull opens a way through boxes that all belong to [owner]. */
    private fun closing(owner: Player, shielded: Set<BoxId> = emptySet()) = allBut(geometry, v(3, 5)).copy(
        owners = geometry.allBoxes().filter { it != BoxId(3, 4) }.associateWith { owner },
        specials = skullAt(BoxId(3, 4)),
        values = geometry.allBoxes().associateWith { 3 },
        shielded = shielded,
    )

    @Test fun aSkullOpensOneOfItsWaysAndTheSamePlayerGoesOn() {
        val state = closing(Player.OPPONENT)
        val ways = SkullRules.ways(geometry, BoxId(3, 4))
        val lengths = HashSet<Int>()
        for (seed in 0 until 40) {
            val board = SkullBoard(state)
            assertEquals(-34 * 3, board.lead)
            board.draw(geometry.indexOf(v(3, 5)), Random(seed))
            val open = (0 until geometry.edgeCount).filter { !board.p.isDrawn(it) }.map(geometry::edgeAt).toSet()
            val way = ways.first { it.lines == open }
            lengths.add(way.boxes.size)
            assertEquals(1, board.mover)
            assertEquals(0, board.skulls)
            // The skull's box is won, the boxes on the way are lost with the points they had.
            assertEquals(-34 * 3 + 3 + 3 * way.boxes.size, board.lead)
            assertTrue(board.p.points.all { it == SkullBoard.NEW_POINTS })
        }
        assertEquals(setOf(3, 4), lengths)
    }

    @Test fun shieldsBreakInsteadOfLines() {
        val board = SkullBoard(closing(Player.OPPONENT, geometry.allBoxes().toSet() - BoxId(3, 4)))
        board.draw(geometry.indexOf(v(3, 5)), Random(1))
        assertEquals(0, board.p.remaining)
        assertEquals(-34 * 3 + 3, board.lead)
    }

    @Test fun positionsThatDifferHaveDifferentKeys() {
        val a = SkullBoard(closing(Player.OPPONENT))
        val b = SkullBoard(closing(Player.OPPONENT))
        assertEquals(a.key(), b.key())
        assertFalse(a.key() == SkullBoard(closing(Player.ME)).key())
        b.draw(geometry.indexOf(v(3, 5)), Random(1))
        assertFalse(a.key() == b.key())
        b.copyFrom(a)
        assertEquals(a.key(), b.key())
    }

    /** A chain of seven boxes in the last column is open at the top; the skull stands in its last box, so it cannot cut the chain. */
    @Test fun aChainIsTakenBeforeItsSkull() {
        val open = (1..7).map { h(it, 4) }
        var state = allBut(geometry, *open.toTypedArray()).copy(
            owners = geometry.allBoxes().filter { it.col != 4 }.associateWith { if (it.col < 2) Player.ME else Player.OPPONENT },
            specials = skullAt(BoxId(6, 4)),
            values = geometry.allBoxes().associateWith { 4 },
        )
        val engine = HybridEngine(Random(1))
        for (row in 0..5) {
            assertEquals(h(row + 1, 4), engine.chooseMove(state, SearchBudget(maxMillis = 60)).move)
            state = Rules.apply(state, h(row + 1, 4)).state
            assertEquals(Player.ME, state.toMove)
        }
    }

    @Test fun severalThreadsFindALegalMoveOnEveryBoard() {
        for (seed in 0 until 12) {
            val r = Random(seed)
            val state = withSums(randomState(geometry, 4 + r.nextInt(40), r), r)
            val engine = HybridEngine(r, threads = 3)
            val open = state.copy(owners = geometry.allBoxes().filter { b -> geometry.edgesOf(b).all { it in state.occupied } }.associateWith { Player.ME })
            val move = engine.chooseMove(open.copy(opponentOpens = seed % 4), SearchBudget(maxMillis = 15)).move
            assertFalse(move in state.occupied)
        }
    }
}
