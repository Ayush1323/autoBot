package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation.HORIZONTAL
import com.mindinventory.autobot.core.models.Orientation.VERTICAL
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.SpecialType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val small = BoardGeometry(2, 3)

    @Test fun legalMovesOnEmptyReferenceBoard() {
        val state = BoardState(BoardGeometry(8, 6))
        assertEquals(82, Rules.legalMoves(state).distinct().size)
    }

    @Test fun drawnAndOutOfBoundsEdgesAreIllegal() {
        val edge = Edge(HORIZONTAL, 0, 0)
        val state = BoardState(small, setOf(edge))
        assertFalse(Rules.isLegal(state, edge))
        assertFalse(Rules.isLegal(state, Edge(HORIZONTAL, 0, 2)))
        assertEquals(small.edgeCount - 1, Rules.legalMoves(state).size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun applyingADrawnEdgeFails() {
        val edge = Edge(VERTICAL, 0, 0)
        Rules.apply(BoardState(small, setOf(edge)), edge)
    }

    @Test fun quietMovePassesTheTurn() {
        val result = Rules.apply(BoardState(small), Edge(HORIZONTAL, 0, 0))
        assertFalse(result.extraTurn)
        assertEquals(Player.OPPONENT, result.state.toMove)
    }

    @Test fun completingABoxScoresAndKeepsTheTurn() {
        val state = BoardState(
            small, setOf(Edge(HORIZONTAL, 0, 0), Edge(HORIZONTAL, 1, 0), Edge(VERTICAL, 0, 0)),
            toMove = Player.OPPONENT,
        )
        val result = Rules.apply(state, Edge(VERTICAL, 0, 1))
        assertEquals(listOf(BoxId(0, 0)), result.completed)
        assertTrue(result.extraTurn)
        assertEquals(Player.OPPONENT, result.state.toMove)
        assertEquals(Player.OPPONENT, result.state.owners[BoxId(0, 0)])
    }

    @Test fun oneEdgeCanCompleteTwoBoxes() {
        val shared = Edge(VERTICAL, 0, 1)
        val result = Rules.apply(BoardState(small, small.allEdges().toSet() - shared), shared)
        assertEquals(2, result.completed.size)
        assertEquals(Player.ME, result.state.toMove)
        assertTrue(Rules.isGameOver(result.state))
    }

    @Test(expected = IllegalStateException::class)
    fun unverifiedMechanicCannotBeEnabled() {
        MechanicRegistry().enable(object : SpecialMechanic {
            override val type = SpecialType.SPIDER
            override val status = VerificationStatus.REQUIRES_VERIFICATION
            override val documentation = ""
            override fun afterMove(before: BoardState, move: Edge, after: BoardState) = after
        })
    }
}
