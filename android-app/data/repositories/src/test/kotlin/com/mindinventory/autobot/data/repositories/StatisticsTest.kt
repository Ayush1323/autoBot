package com.mindinventory.autobot.data.repositories

import com.mindinventory.autobot.core.models.MatchOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatisticsTest {
    private fun match(outcome: MatchOutcome, duration: Long = 1000, moves: Int = 1, eval: Long = 10, conf: Double = 0.9) =
        MatchFigures(outcome, duration, moves, eval, conf)

    @Test
    fun emptyHistoryHasNoAverages() {
        val s = computeStatistics(emptyList(), emptyList(), 0)
        assertEquals(0, s.totalMatches)
        assertNull(s.winPercent)
        assertNull(s.averageMatchMillis)
        assertNull(s.averageEvalMillis)
        assertNull(s.averageConfidence)
    }

    @Test
    fun winPercentExcludesUnknownOutcomes() {
        val s = computeStatistics(
            listOf(MatchOutcome.WIN, MatchOutcome.LOSS, MatchOutcome.DRAW, MatchOutcome.WIN, MatchOutcome.UNKNOWN)
                .map { match(it) },
            emptyList(), 0,
        )
        assertEquals(5, s.totalMatches)
        assertEquals(1, s.unknownOutcomes)
        assertEquals(50.0, s.winPercent!!, 1e-9)
    }

    @Test
    fun onlyUnknownOutcomesGiveNoWinPercent() {
        assertNull(computeStatistics(listOf(match(MatchOutcome.UNKNOWN)), emptyList(), 0).winPercent)
    }

    @Test
    fun moveAveragesAreWeightedByMoves() {
        val s = computeStatistics(
            listOf(
                match(MatchOutcome.WIN, duration = 2000, moves = 1, eval = 100, conf = 0.86),
                match(MatchOutcome.LOSS, duration = 4000, moves = 3, eval = 20, conf = 0.98),
                match(MatchOutcome.LOSS, duration = 0, moves = 0, eval = 0, conf = 0.0),
            ),
            listOf(5000, 7000), 4,
        )
        assertEquals(2000L, s.averageMatchMillis)
        assertEquals(40L, s.averageEvalMillis)
        assertEquals(0.95, s.averageConfidence!!, 1e-9)
        assertEquals(12_000L, s.totalRuntimeMillis)
        assertEquals(4, s.errors)
    }
}
