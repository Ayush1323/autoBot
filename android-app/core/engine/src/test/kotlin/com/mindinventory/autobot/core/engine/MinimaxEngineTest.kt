package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.rules.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MinimaxEngineTest {
    private val engine = MinimaxEngine()
    private val reference = BoardGeometry(8, 6)

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFinishedGame() {
        engine.chooseMove(allBut(BoardGeometry(3, 3)))
    }

    @Test fun takesTwoBoxesAtOnce() {
        val g = BoardGeometry(2, 3)
        val decision = engine.chooseMove(allBut(g, v(0, 1)))
        assertEquals(v(0, 1), decision.move)
        assertEquals(2, decision.score)
        assertTrue(decision.exact)
    }

    @Test fun takesFreeBoxOnReferenceBoard() {
        val state = BoardState(reference, setOf(h(0, 0), h(1, 0), v(0, 0)))
        assertEquals(v(0, 1), engine.chooseMove(state, SearchBudget(maxMillis = 200)).move)
    }

    @Test fun avoidsGivingAwayBoxesWhileSafeMovesExist() {
        val state = BoardState(reference, setOf(h(0, 0), v(0, 0), h(3, 2), v(3, 2)))
        val decision = engine.chooseMove(state, SearchBudget(maxMillis = 300))
        assertEquals(0, ChainAnalyzer().boxesConceded(state, decision.move))
        assertFalse(decision.exact)
    }

    @Test fun declinesLastTwoBoxesToKeepControl() {
        // Row 0: an opened 4-box chain. Row 2: an unopened 4-box chain. Row 1 is fully drawn.
        val g = BoardGeometry(4, 5)
        val state = allBut(g, v(0, 1), v(0, 2), v(0, 3), v(0, 4), v(2, 0), v(2, 1), v(2, 2), v(2, 3), v(2, 4))
        var result = Rules.apply(state, engine.chooseMove(state).move)
        assertTrue(result.extraTurn)
        // With two boxes of the opened chain left, the engine hands them over (double-dealing).
        result = Rules.apply(result.state, engine.chooseMove(result.state).move)
        val decision = engine.chooseMove(result.state)
        assertTrue(decision.exact)
        assertEquals(v(0, 4), decision.move)
        assertFalse(Rules.apply(result.state, decision.move).extraTurn)
    }

    @Test fun opensTwoChainInTheMiddle() {
        // A 2-box chain and a 3-box chain. Opening an end of the short one (half-hearted)
        // would let the opponent decline both boxes and make us open the long one.
        val g = BoardGeometry(3, 4)
        val state = allBut(g, v(0, 0), v(0, 1), v(0, 2), v(0, 3), v(1, 0), v(1, 1), h(2, 1))
        val decision = engine.chooseMove(state)
        assertTrue(decision.exact)
        assertEquals(1, decision.score)
        assertEquals(v(1, 1), decision.move)
    }

    @Test fun respectsBudgetOnEmptyReferenceBoard() {
        val state = BoardState(reference)
        engine.chooseMove(state, SearchBudget(maxMillis = 50)) // warm up class loading
        val started = System.nanoTime()
        val decision = engine.chooseMove(state, SearchBudget(maxMillis = 200))
        val elapsed = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $elapsed ms", elapsed < 600)
        assertTrue(Rules.isLegal(state, decision.move))
        assertFalse(decision.exact)
        assertTrue(decision.depthReached >= 1)
    }

    @Test fun respectsNodeAndDepthLimits() {
        val state = BoardState(reference)
        assertTrue(engine.chooseMove(state, SearchBudget(maxNodes = 500)).nodes <= 500)
        assertEquals(2, engine.chooseMove(state, SearchBudget(maxMillis = 10_000, maxDepth = 2)).depthReached)
    }

    @Test fun tinyBudgetStillReturnsLegalMove() {
        val random = Random(11)
        val budgets = listOf(SearchBudget(0, 0, 0), SearchBudget(maxNodes = 1), SearchBudget(maxMillis = 0))
        repeat(100) {
            val state = randomState(reference, random.nextInt(1, 83), random)
            for (budget in budgets) {
                val decision = engine.chooseMove(state, budget)
                assertTrue(Rules.isLegal(state, decision.move))
                assertFalse(decision.exact)
            }
        }
    }

    @Test fun exactResultsDoNotDependOnOwnership() {
        val random = Random(12)
        val state = randomState(BoardGeometry(4, 4), 12, random)
        val owned = state.copy(owners = emptyMap(), toMove = state.toMove.other())
        assertEquals(engine.chooseMove(state).score, engine.chooseMove(owned).score)
    }

    @Test fun supportsBoardsWithMoreThan128Edges() {
        val state = BoardState(BoardGeometry(12, 10))
        assertTrue(Rules.isLegal(state, engine.chooseMove(state, SearchBudget(maxMillis = 100)).move))
    }

    @Test fun playsFullReferenceGameLegally() {
        var state = BoardState(reference)
        while (!Rules.isGameOver(state)) {
            state = Rules.apply(state, engine.chooseMove(state, SearchBudget(maxMillis = 20)).move).state
        }
        assertEquals(35, state.owners.size)
    }
}
