package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.models.MatchOutcome

enum class LogLevel { INFO, WARNING, ERROR }

data class MatchRecord(
    val sessionId: String,
    val startedAtEpochMillis: Long,
    val durationMillis: Long,
    val outcome: MatchOutcome,
    val movesMade: Int,
    val averageEvalMillis: Long,
    /** Mean confidence of the board readings acted on. This is not measured accuracy. */
    val averageConfidence: Double,
)

interface SessionLog {
    suspend fun event(sessionId: String, level: LogLevel, message: String)
    suspend fun matchFinished(record: MatchRecord)
    suspend fun sessionFinished(sessionId: String, activeMillis: Long, stopReason: String)
}

/** Returns a reason to stop (low battery, overheating, ...) or null when safe. */
fun interface SafetyMonitor {
    fun unsafeReason(): String?
}
