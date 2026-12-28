package com.mindinventory.autobot.automation.session

import kotlinx.coroutines.CancellationException

internal class TolerantLog(private val target: SessionLog) : SessionLog {
    private suspend fun attempt(write: suspend () -> Unit) {
        try {
            write()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The record is lost. There is nowhere else to report it.
        }
    }

    override suspend fun event(sessionId: String, level: LogLevel, message: String) =
        attempt { target.event(sessionId, level, message) }

    override suspend fun matchFinished(record: MatchRecord) = attempt { target.matchFinished(record) }

    override suspend fun sessionFinished(sessionId: String, activeMillis: Long, stopReason: String) =
        attempt { target.sessionFinished(sessionId, activeMillis, stopReason) }
}
