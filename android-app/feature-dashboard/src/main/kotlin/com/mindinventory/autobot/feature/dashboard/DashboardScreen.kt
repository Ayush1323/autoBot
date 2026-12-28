package com.mindinventory.autobot.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mindinventory.autobot.automation.session.LogLevel
import com.mindinventory.autobot.data.repositories.LogEntry
import com.mindinventory.autobot.data.repositories.Statistics
import java.text.DateFormat
import java.util.Date
import java.util.Locale

fun formatDuration(millis: Long): String {
    val seconds = millis / 1000
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
}

@Composable
fun DashboardScreen(stats: Statistics, log: List<LogEntry>, modifier: Modifier = Modifier) {
    val none = "-"
    val tiles = listOf(
        "Total runtime" to formatDuration(stats.totalRuntimeMillis),
        "Total matches" to stats.totalMatches.toString(),
        "Wins" to stats.wins.toString(),
        "Losses" to stats.losses.toString(),
        "Draws" to stats.draws.toString(),
        "Win rate (known results)" to (stats.winPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: none),
        "Avg match duration" to (stats.averageMatchMillis?.let(::formatDuration) ?: none),
        "Avg move evaluation" to (stats.averageEvalMillis?.let { "$it ms" } ?: none),
        "Avg recognition confidence" to
            (stats.averageConfidence?.let { String.format(Locale.US, "%.1f%%", it * 100) } ?: none),
        "Errors" to stats.errors.toString(),
    )
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { Text("Statistics", style = MaterialTheme.typography.headlineSmall) }
        items(tiles.chunked(2)) { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (label, value) -> StatTile(label, value, Modifier.weight(1f)) }
            }
        }
        item {
            Text(
                "Confidence is the recognizer's own score, not measured accuracy. " +
                    "${stats.unknownOutcomes} match(es) have an unknown result.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item { Text("Recent log", style = MaterialTheme.typography.titleMedium) }
        if (log.isEmpty()) item { Text("Nothing logged yet.") }
        items(log) { LogLine(it) }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall)
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun LogLine(entry: LogEntry) {
    val time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(entry.atEpochMillis))
    Text(
        "$time  ${entry.level}  ${entry.message}",
        style = MaterialTheme.typography.bodySmall,
        color = if (entry.level == LogLevel.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
}
