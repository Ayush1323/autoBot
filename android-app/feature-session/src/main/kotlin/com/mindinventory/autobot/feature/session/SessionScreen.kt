package com.mindinventory.autobot.feature.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mindinventory.autobot.automation.session.SessionState
import com.mindinventory.autobot.automation.session.SessionStatus

data class InstalledApp(val name: String, val packageName: String)

/** The one question currently shown to the user, if any. */
enum class Prompt { NONE, CHOOSE_GAME, RULES, TAPPING, SETTINGS }

data class SessionUiState(
    val running: Boolean,
    val status: SessionStatus,
    val gameName: String?,
    val apps: List<InstalledApp>,
    val prompt: Prompt,
    val maxRuntimeMinutes: String,
    val dragGesture: Boolean,
    val useCards: Boolean,
    val message: String? = null,
)

interface SessionActions {
    fun start()
    fun pause()
    fun resume()
    fun emergencyStop()
    fun show(prompt: Prompt)
    fun chooseGame(packageName: String)
    fun acceptRules()
    fun setMaxRuntimeMinutes(value: String)
    fun setDragGesture(value: Boolean)
    fun setUseCards(value: Boolean)
    fun openAccessibilitySettings()
    fun openHistory()
}

@Composable
fun SessionScreen(state: SessionUiState, actions: SessionActions, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Autobot", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        if (state.running) Running(state, actions) else Idle(state, actions)
    }
    Prompts(state, actions)
}

@Composable
private fun Idle(state: SessionUiState, actions: SessionActions) {
    Text(state.gameName?.let { "Game: $it" } ?: "Dots & Boxes helper", color = Color.Gray)
    Button(
        actions::start,
        shape = CircleShape,
        modifier = Modifier.padding(vertical = 24.dp).size(220.dp),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp),
    ) { Text("START", fontSize = 40.sp, fontWeight = FontWeight.Bold) }
    state.message?.let { Text(it, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.primary) }
    if (state.status.state == SessionState.STOPPED) {
        Text("Last run: ${state.status.detail}", textAlign = TextAlign.Center, color = Color.Gray)
    }
    Text(
        "1. Press START\n2. Open a Friendly Challenge match\n3. Autobot plays your turns\n\n" +
            "To stop: press Volume down",
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TextButton(actions::openHistory) { Text("History") }
        TextButton({ actions.show(Prompt.SETTINGS) }) { Text("Settings") }
    }
}

@Composable
private fun Running(state: SessionUiState, actions: SessionActions) {
    val paused = state.status.state == SessionState.PAUSED
    Text(if (paused) "Paused" else "Working", style = MaterialTheme.typography.titleLarge)
    Text(state.status.detail, textAlign = TextAlign.Center)
    Text("Moves played: ${state.status.movesMade}", color = Color.Gray)
    Button(
        actions::emergencyStop,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.padding(vertical = 24.dp).size(220.dp),
    ) { Text("STOP", fontSize = 40.sp, fontWeight = FontWeight.Bold) }
    OutlinedButton(if (paused) actions::resume else actions::pause, Modifier.fillMaxWidth().height(52.dp)) {
        Text(if (paused) "Resume" else "Pause")
    }
}

@Composable
private fun Prompts(state: SessionUiState, actions: SessionActions) {
    val close = { actions.show(Prompt.NONE) }
    when (state.prompt) {
        Prompt.NONE -> Unit
        Prompt.CHOOSE_GAME -> AlertDialog(
            onDismissRequest = close,
            confirmButton = { TextButton(close) { Text("Cancel") } },
            title = { Text("Which app is your game?") },
            text = {
                LazyColumn {
                    items(state.apps, key = { it.packageName }) { app ->
                        Text(
                            app.name,
                            Modifier.fillMaxWidth().clickable { actions.chooseGame(app.packageName) }
                                .padding(vertical = 14.dp),
                        )
                    }
                }
            },
        )
        Prompt.RULES -> AlertDialog(
            onDismissRequest = close,
            confirmButton = { Button(actions::acceptRules) { Text("I agree") } },
            dismissButton = { TextButton(close) { Text("Cancel") } },
            title = { Text("Friendly matches only") },
            text = {
                Text(
                    "Use Autobot only in a Friendly Challenge with someone who knows you are using a bot. " +
                        "Do not use it in online PLAY matches against strangers.",
                )
            },
        )
        Prompt.TAPPING -> AlertDialog(
            onDismissRequest = close,
            confirmButton = { Button(actions::openAccessibilitySettings) { Text("Open settings") } },
            dismissButton = { TextButton(close) { Text("Cancel") } },
            title = { Text("Allow tapping (one time)") },
            text = {
                Text(
                    "In the next screen open Installed apps, then Autobot, and turn it ON. " +
                        "Then come back and press START.\n\nIf it says \"Restricted setting\": open phone " +
                        "Settings, Apps, Autobot, the menu at the top, Allow restricted settings.",
                )
            },
        )
        Prompt.SETTINGS -> AlertDialog(
            onDismissRequest = close,
            confirmButton = { TextButton(close) { Text("Done") } },
            title = { Text("Settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ actions.show(Prompt.CHOOSE_GAME) }, Modifier.fillMaxWidth()) {
                        Text("Change game")
                    }
                    Text("Stop after")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("60", "120", "240").forEach {
                            FilterChip(state.maxRuntimeMinutes == it, { actions.setMaxRuntimeMinutes(it) }, { Text("$it min") })
                        }
                    }
                    Text("Use power cards (soldier and masked man)")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(state.useCards, { actions.setUseCards(true) }, { Text("On") })
                        FilterChip(!state.useCards, { actions.setUseCards(false) }, { Text("Off") })
                    }
                    Text("How a line is drawn")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!state.dragGesture, { actions.setDragGesture(false) }, { Text("Tap") })
                        FilterChip(state.dragGesture, { actions.setDragGesture(true) }, { Text("Drag") })
                    }
                }
            },
        )
    }
}
