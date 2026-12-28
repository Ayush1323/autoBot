package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainAnalyzerTest {
    private val analyzer = ChainAnalyzer()

    /** One row of three boxes with the top and bottom drawn. */
    private val corridor = BoardState(BoardGeometry(2, 4), setOf(h(0, 0), h(0, 1), h(0, 2), h(1, 0), h(1, 1), h(1, 2)))

    @Test fun emptyBoardHasNoStructuresAndAllMovesSafe() {
        val analysis = analyzer.analyze(BoardState(BoardGeometry(8, 6)))
        assertTrue(analysis.structures.isEmpty())
        assertTrue(analysis.capturable.isEmpty())
        assertEquals(82, analysis.safeMoves.size)
    }

    @Test fun findsChainInPathOrder() {
        val analysis = analyzer.analyze(corridor)
        val chain = analysis.structures.single()
        assertEquals(StructureKind.CHAIN, chain.kind)
        assertEquals(listOf(0, 1, 2), chain.boxes.map { it.col }.sorted())
        assertEquals(1, chain.boxes[1].col)
        assertFalse(chain.opened)
        assertEquals(1, analysis.longChainCount)
        assertTrue(analysis.safeMoves.isEmpty())
        assertEquals(3, analyzer.boxesConceded(corridor, v(0, 0)))
    }

    @Test fun openedChainIsFlagged() {
        val analysis = analyzer.analyze(corridor.copy(occupied = corridor.occupied + v(0, 0)))
        assertEquals(listOf(BoxId(0, 0)), analysis.capturable)
        assertTrue(analysis.structures.single().opened)
        assertEquals(2, analysis.structures.single().length)
    }

    @Test fun findsLoop() {
        val g = BoardGeometry(3, 3)
        val outline = setOf(h(0, 0), h(0, 1), h(2, 0), h(2, 1), v(0, 0), v(1, 0), v(0, 2), v(1, 2))
        val analysis = analyzer.analyze(BoardState(g, outline))
        assertEquals(1, analysis.loopCount)
        assertEquals(4, analysis.structures.single().length)
        assertEquals(0, analysis.longChainCount)
    }

    @Test fun safeMovesNeverConcedeABox() {
        val state = BoardState(BoardGeometry(3, 3), setOf(h(0, 0), v(0, 0)))
        val analysis = analyzer.analyze(state)
        assertFalse(h(1, 0) in analysis.safeMoves)
        assertFalse(v(0, 1) in analysis.safeMoves)
        analysis.safeMoves.forEach { assertEquals(0, analyzer.boxesConceded(state, it)) }
    }

    @Test fun loonyEndgameValues() {
        val loony = LoonyEndgame()
        assertEquals(0, loony.value(emptyList()))
        assertEquals(-3, loony.value(listOf(3)))
        assertEquals(-4, loony.value(emptyList(), listOf(4)))
        // Open the 1-box chain, then the responder must open the long one.
        assertEquals(3, loony.value(listOf(1, 4)))
    }

    @Test fun longChainRuleParity() {
        val state = BoardState(BoardGeometry(8, 6))
        assertTrue(analyzer.longChainRuleFavoursFirstPlayer(state, 0))
        assertFalse(analyzer.longChainRuleFavoursFirstPlayer(state, 1))
    }
}
