package com.mindinventory.autobot.data.repositories

import com.mindinventory.autobot.core.models.MatchOutcome

data class Statistics(
    val totalMatches: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val draws: Int = 0,
    val unknownOutcomes: Int = 0,
    /** Wins over matches with a known outcome; null when there are none. */
    val winPercent: Double? = null,
    val averageMatchMillis: Long? = null,
    /** Averaged over every move made, not over matches. */
    val averageEvalMillis: Long? = null,
    /** Mean recognition confidence of the readings acted on. This is not measured accuracy. */
    val averageConfidence: Double? = null,
    val errors: Int = 0,
    val totalRuntimeMillis: Long = 0,
)

/** The per-match figures the statistics are computed from. */
data class MatchFigures(
    val outcome: MatchOutcome,
    val durationMillis: Long,
    val movesMade: Int,
    val averageEvalMillis: Long,
    val averageConfidence: Double,
)

fun computeStatistics(matches: List<MatchFigures>, sessionActiveMillis: List<Long>, errors: Int): Statistics {
    val wins = matches.count { it.outcome == MatchOutcome.WIN }
    val losses = matches.count { it.outcome == MatchOutcome.LOSS }
    val draws = matches.count { it.outcome == MatchOutcome.DRAW }
    val known = wins + losses + draws
    val moves = matches.sumOf { it.movesMade.toLong() }
    return Statistics(
        totalMatches = matches.size,
        wins = wins,
        losses = losses,
        draws = draws,
        unknownOutcomes = matches.size - known,
        winPercent = if (known == 0) null else wins * 100.0 / known,
        averageMatchMillis = if (matches.isEmpty()) null else matches.sumOf { it.durationMillis } / matches.size,
        averageEvalMillis = if (moves == 0L) null else matches.sumOf { it.averageEvalMillis * it.movesMade } / moves,
        averageConfidence = if (moves == 0L) null else matches.sumOf { it.averageConfidence * it.movesMade } / moves,
        errors = errors,
        totalRuntimeMillis = sessionActiveMillis.sum(),
    )
}
