package com.mindinventory.autobot.data.repositories

import android.content.Context
import com.mindinventory.autobot.automation.session.LogLevel
import com.mindinventory.autobot.automation.session.MatchRecord
import com.mindinventory.autobot.automation.session.SessionLog
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.data.database.AutobotDatabase
import com.mindinventory.autobot.data.database.LogEventEntity
import com.mindinventory.autobot.data.database.MatchEntity
import com.mindinventory.autobot.data.database.SessionDao
import com.mindinventory.autobot.data.database.SessionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

data class LogEntry(val atEpochMillis: Long, val level: LogLevel, val message: String)

class SessionRepository(
    private val dao: SessionDao,
    private val now: () -> Long = System::currentTimeMillis,
) : SessionLog {

    override suspend fun event(sessionId: String, level: LogLevel, message: String) {
        dao.insertEvent(LogEventEntity(sessionId = sessionId, atEpochMillis = now(), level = level.name, message = message))
    }

    override suspend fun matchFinished(record: MatchRecord) {
        dao.insertMatch(
            MatchEntity(
                sessionId = record.sessionId,
                startedAtEpochMillis = record.startedAtEpochMillis,
                durationMillis = record.durationMillis,
                outcome = record.outcome.name,
                movesMade = record.movesMade,
                averageEvalMillis = record.averageEvalMillis,
                averageConfidence = record.averageConfidence,
            ),
        )
    }

    override suspend fun sessionFinished(sessionId: String, activeMillis: Long, stopReason: String) {
        dao.insertSession(SessionEntity(sessionId, now(), activeMillis, stopReason))
    }

    val statistics: Flow<Statistics> = combine(
        dao.matches(),
        dao.sessions(),
        dao.countEvents(LogLevel.ERROR.name),
    ) { matches, sessions, errors ->
        computeStatistics(matches.map { it.figures() }, sessions.map { it.activeMillis }, errors)
    }

    fun recentLog(limit: Int = 50): Flow<List<LogEntry>> = dao.recentEvents(limit).map { events ->
        events.map { LogEntry(it.atEpochMillis, LogLevel.valueOf(it.level), it.message) }
    }

    private fun MatchEntity.figures() = MatchFigures(
        MatchOutcome.valueOf(outcome), durationMillis, movesMade, averageEvalMillis, averageConfidence,
    )

    companion object {
        fun create(context: Context) = SessionRepository(AutobotDatabase.create(context).sessionDao())
    }
}
