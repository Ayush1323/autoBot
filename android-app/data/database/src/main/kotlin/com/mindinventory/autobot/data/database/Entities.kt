package com.mindinventory.autobot.data.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "matches")
data class MatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val startedAtEpochMillis: Long,
    val durationMillis: Long,
    /** MatchOutcome name. */
    val outcome: String,
    val movesMade: Int,
    val averageEvalMillis: Long,
    val averageConfidence: Double,
)

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val sessionId: String,
    val endedAtEpochMillis: Long,
    val activeMillis: Long,
    val stopReason: String,
)

@Entity(tableName = "log_events")
data class LogEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val atEpochMillis: Long,
    /** LogLevel name. */
    val level: String,
    val message: String,
)
