package com.example.abx.ui.screens

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.abx.core.LogcatLevel
import com.example.abx.ui.AbxUiState
import com.example.abx.ui.TerminalRouteMode
import com.example.abx.ui.components.AbxPanelCard
import com.example.abx.ui.components.AbxSectionHeader
import com.example.abx.ui.components.PrivilegeTierBadge
import com.example.ui.theme.MonoCodeStyle

@Composable
fun AdbTerminalScreen(
    state: AbxUiState,
    onSelectMode: (TerminalRouteMode) -> Unit,
    onExecuteCommand: (String) -> Unit,
    onClearTerminal: () -> Unit,
    onOpenLogcat: () -> Unit
) {
    var commandInput by remember { mutableStateOf("") }
    val quickCmds = listOf(
        "id",
        "getprop ro.product.model",
        "uname -a",
        "pm list packages -3 | head -n 15",
        "dumpsys battery"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AbxSectionHeader(
                title = "Terminal Système",
                subtitle = state.activeTarget?.let { "Cible ADB : ${it.title}" }
                    ?: if (state.daemonStatus.isRunning) "Démon Binder actif"
                    else if (state.rootStatus.isGranted) "Root UID 0 disponible"
                    else "Shell local non privilégié",
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(onClick = onOpenLogcat, modifier = Modifier.testTag("open_logcat_btn")) {
                Text("Logcat")
            }
            IconButton(onClick = onClearTerminal) {
                Icon(Icons.Filled.ClearAll, contentDescription = "Effacer terminal")
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TerminalRouteMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.terminalMode == mode,
                    onClick = { onSelectMode(mode) },
                    label = { Text(mode.label) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            quickCmds.forEach { cmd ->
                FilledTonalButton(
                    onClick = { onExecuteCommand(cmd) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(cmd, style = MonoCodeStyle)
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.terminalHistory, key = { it.id }) { line ->
                AbxPanelCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = line.prompt,
                            style = MonoCodeStyle,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        PrivilegeTierBadge(tier = line.tier)
                    }
                    Text(
                        text = line.output,
                        style = MonoCodeStyle,
                        color = if (line.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = commandInput,
                onValueChange = { commandInput = it },
                label = { Text("Commande shell") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (commandInput.isNotBlank()) {
                        onExecuteCommand(commandInput)
                        commandInput = ""
                    }
                }),
                modifier = Modifier.weight(1f).testTag("terminal_input")
            )
            FilledTonalButton(
                onClick = {
                    if (commandInput.isNotBlank()) {
                        onExecuteCommand(commandInput)
                        commandInput = ""
                    }
                },
                modifier = Modifier.testTag("terminal_send_btn")
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Exécuter")
            }
        }
    }
}

@Composable
fun LogcatViewerScreen(
    state: AbxUiState,
    onStartStream: () -> Unit,
    onStopStream: () -> Unit,
    onTogglePause: () -> Unit,
    onClear: () -> Unit,
    onLevelChange: (LogcatLevel) -> Unit,
    onSearchChange: (String) -> Unit
) {
    val context = LocalContext.current
    val filtered = state.logcatLines.filter { entry ->
        entry.level.ordinal >= state.logcatMinLevel.ordinal &&
            (state.logcatSearch.isBlank() ||
                entry.tag.contains(state.logcatSearch, ignoreCase = true) ||
                entry.message.contains(state.logcatSearch, ignoreCase = true))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AbxSectionHeader(
                title = "Logcat Viewer",
                subtitle = state.activeTarget?.let { "Flux direct depuis ${it.title}" }
                    ?: "Flux local (connectez une cible USB/Wi-Fi pour le logcat distant)",
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                val text = filtered.joinToString("\n") { it.rawLine }
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "ABX Logcat Export")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(Intent.createChooser(share, "Exporter Logcat"))
            }) {
                Icon(Icons.Filled.Share, contentDescription = "Exporter Logcat")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!state.isLogcatStreaming) {
                FilledTonalButton(onClick = onStartStream, modifier = Modifier.testTag("logcat_start_btn")) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Démarrer")
                }
            } else {
                FilledTonalButton(onClick = onStopStream, modifier = Modifier.testTag("logcat_stop_btn")) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Arrêter")
                }
                FilledTonalButton(onClick = onTogglePause) {
                    Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (state.isLogcatPaused) "Reprendre" else "Pause")
                }
            }
            FilledTonalButton(onClick = onClear) {
                Text("Vider")
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LogcatLevel.entries.forEach { lvl ->
                FilterChip(
                    selected = state.logcatMinLevel == lvl,
                    onClick = { onLevelChange(lvl) },
                    label = { Text("${lvl.code} (${lvl.label})") }
                )
            }
        }

        OutlinedTextField(
            value = state.logcatSearch,
            onValueChange = onSearchChange,
            label = { Text("Filtrer par tag ou message") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(filtered.takeLast(250)) { entry ->
                val badgeColor = when (entry.level) {
                    LogcatLevel.ERROR -> MaterialTheme.colorScheme.error
                    LogcatLevel.WARN -> MaterialTheme.colorScheme.tertiary
                    LogcatLevel.INFO -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                        Text(
                            text = "[${entry.level.code}] ${entry.tag}",
                            style = MonoCodeStyle,
                            color = badgeColor
                        )
                        Text(
                            text = entry.message,
                            style = MonoCodeStyle,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}
