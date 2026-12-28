package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class OptimalityTest {
    private val engine = MinimaxEngine()
    private val unlimited = SearchBudget(maxMillis = 60_000, maxNodes = 50_000_000, maxDepth = 128)

    private fun verify(
        geometry: BoardGeometry, open: IntRange, positions: Int, seed: Int, gifts: Double = 0.0, values: Boolean = false,
    ) {
        val plain = BruteForce(geometry)
        val random = Random(seed)
        repeat(positions) {
            val state = withGifts(randomState(geometry, open.random(random), random), gifts, random)
                .let { if (values) withValues(it, random) else it }
            val brute = if (state.specials.isEmpty() && !values) plain else BruteForce(geometry, state.specials, state.values)
            val mask = brute.mask(state)
            val decision = engine.chooseMove(state, unlimited)
            val context = "$geometry drawn=${state.occupied} values=${state.values.values}"
            assertTrue(context, decision.exact)
            assertEquals(context, brute.value(mask), decision.score)
            assertEquals(context, brute.value(mask), brute.moveValue(mask, geometry.indexOf(decision.move)))
        }
    }

    @Test fun threeByThreeDots() = verify(BoardGeometry(3, 3), 1..12, 600, 1)

    @Test fun fourByThreeDots() = verify(BoardGeometry(4, 3), 1..17, 400, 2)

    @Test fun threeByFourDots() = verify(BoardGeometry(3, 4), 1..17, 200, 3)

    @Test fun fourByFourDotEndgames() = verify(BoardGeometry(4, 4), 6..18, 150, 4)

    @Test fun threeBySixDotEndgames() = verify(BoardGeometry(3, 6), 6..18, 100, 5)

    @Test fun boxesWithGifts() {
        verify(BoardGeometry(3, 3), 1..12, 400, 21, gifts = 0.3)
        verify(BoardGeometry(4, 3), 1..14, 150, 22, gifts = 0.3)
        verify(BoardGeometry(3, 6), 6..14, 100, 23, gifts = 0.2)
        verify(BoardGeometry(4, 4), 6..15, 100, 24, gifts = 0.2)
    }

    /** Some boxes cost a point: taking every open box is then wrong. */
    @Test fun boxesWithDifferentPoints() {
        verify(BoardGeometry(3, 3), 1..12, 600, 31, values = true)
        verify(BoardGeometry(4, 3), 1..15, 200, 32, values = true)
        verify(BoardGeometry(3, 6), 6..14, 100, 33, values = true)
        verify(BoardGeometry(4, 4), 6..15, 100, 34, values = true)
    }

    @Test fun emptySmallBoards() {
        for (geometry in listOf(BoardGeometry(2, 2), BoardGeometry(3, 3), BoardGeometry(4, 3))) {
            val decision = engine.chooseMove(BoardState(geometry), unlimited)
            assertTrue(decision.exact)
            assertEquals(BruteForce(geometry).value(0), decision.score)
        }
    }

    /** The shortcut used for chain-and-loop positions must agree with exhaustive search. */
    @Test fun loonyShortcutMatchesBruteForce() {
        var checked = 0
        val loony = LoonyEndgame()
        for ((geometry, seed) in listOf(BoardGeometry(3, 4) to 6, BoardGeometry(4, 4) to 7, BoardGeometry(3, 6) to 8)) {
            val brute = BruteForce(geometry)
            val random = Random(seed)
            val analyzer = ChainAnalyzer()
            repeat(150) {
                // Draw edges while no box gets a third side, until every box has two sides or we are stuck.
                var state = BoardState(geometry)
                for (edge in geometry.allEdges().shuffled(random)) {
                    if (edge in analyzer.analyze(state).safeMoves) state = state.copy(occupied = state.occupied + edge)
                }
                val analysis = analyzer.analyze(state)
                if (analysis.structures.sumOf { it.length } != geometry.boxCount) return@repeat
                val loops = analysis.structures.filter { it.kind == StructureKind.LOOP }.map { it.length }
                val chains = analysis.structures.filter { it.kind == StructureKind.CHAIN }.map { it.length }
                assertEquals("${state.occupied}", brute.value(brute.mask(state)), loony.value(chains, loops))
                val gifts = withGifts(state, 0.3, random)
                val p = Position(gifts)
                assertEquals(
                    "$gifts", BruteForce(geometry, gifts.specials).value(brute.mask(state)), loony.value(p, structuresOf(p)),
                )
                checked++
            }
        }
        assertTrue("only $checked positions", checked > 20)
    }
}
