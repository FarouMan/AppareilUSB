package com.example.abx.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Api
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.abx.core.PrivilegeTier
import com.example.abx.storage.AbxThemeMode
import com.example.abx.ui.AbxUiState
import com.example.abx.ui.components.AbxPanelCard
import com.example.abx.ui.components.AbxSectionHeader
import com.example.abx.ui.components.KeyValueRow
import com.example.abx.ui.components.PrivilegeTierBadge
import com.example.ui.theme.MonoCodeStyle

private data class EngineMenuEntry(
    val route: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val testTag: String
)

@Composable
fun EnginesHubScreen(
    state: AbxUiState,
    onNavigateRoute: (String) -> Unit,
    onSetThemeMode: (AbxThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit
) {
    val entries = listOf(
        EngineMenuEntry(
            route = "root_manager",
            title = "Root Manager",
            subtitle = if (state.rootStatus.isGranted) "${state.rootStatus.solution.displayName} (UID 0)" else "Magisk / KernelSU / KSU Next / APatch",
            icon = Icons.Filled.AdminPanelSettings,
            testTag = "hub_root_manager"
        ),
        EngineMenuEntry(
            route = "shizuku_engine",
            title = "Moteur Shizuku Alternatif",
            subtitle = if (state.daemonStatus.isRunning) "Démon Binder actif (UID ${state.daemonStatus.daemonUid})" else "Service Binder IPC & apps clientes",
            icon = Icons.Filled.Layers,
            testTag = "hub_shizuku_engine"
        ),
        EngineMenuEntry(
            route = "permission_manager",
            title = "Permission Manager",
            subtitle = "Permissions runtime ABX & gestion pm grant/revoke sur cible",
            icon = Icons.Filled.ManageAccounts,
            testTag = "hub_permission_manager"
        ),
        EngineMenuEntry(
            route = "logcat",
            title = "Logcat Viewer",
            subtitle = "Streaming logcat temps réel USB/Wi-Fi",
            icon = Icons.Filled.BugReport,
            testTag = "hub_logcat"
        ),
        EngineMenuEntry(
            route = "device_info",
            title = "Device Information",
            subtitle = "Propriétés getprop cible & télémétrie matérielle Redmi Note 11",
            icon = Icons.Filled.Info,
            testTag = "hub_device_info"
        ),
        EngineMenuEntry(
            route = "security_center",
            title = "Security Center",
            subtitle = "Clé RSA-2048 ADB, empreinte SHA-256 & journal d'audit",
            icon = Icons.Filled.Security,
            testTag = "hub_security_center"
        ),
        EngineMenuEntry(
            route = "developer_api",
            title = "Developer API",
            subtitle = "Contrat Binder IPC ABX & test loopback en direct",
            icon = Icons.Filled.Api,
            testTag = "hub_developer_api"
        )
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            AbxSectionHeader(
                title = "Moteurs & Administration",
                subtitle = "Tous les modules système d'Android Bridge X"
            )
        }

        items(entries, key = { it.route }) { item ->
            AbxPanelCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onNavigateRoute(item.route) }
                        .testTag(item.testTag),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.title,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(item.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            AbxPanelCard {
                Text("Apparence", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AbxThemeMode.entries.forEach { mode ->
                        val selected = state.preferences.themeMode == mode
                        if (selected) {
                            Button(onClick = { onSetThemeMode(mode) }) { Text(mode.name) }
                        } else {
                            OutlinedButton(onClick = { onSetThemeMode(mode) }) { Text(mode.name) }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Couleur dynamique Material You (Android 12+)", style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = state.preferences.dynamicColorEnabled,
                        onCheckedChange = onSetDynamicColor
                    )
                }
            }
        }
    }
}

@Composable
fun RootManagerScreen(
    state: AbxUiState,
    onProbeRoot: () -> Unit,
    onRunRootDiagnosticCommand: (String) -> Unit
) {
    val root = state.rootStatus
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            AbxSectionHeader(
                title = "Root Manager",
                subtitle = "Détection Magisk, KernelSU, KernelSU Next & APatch"
            )
        }

        item {
            AbxPanelCard(highlighted = root.isGranted) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(root.solution.displayName, style = MaterialTheme.typography.titleMedium)
                    PrivilegeTierBadge(if (root.isGranted) PrivilegeTier.ROOT_UID0 else PrivilegeTier.APP_USER)
                }
                Text(root.diagnosticMessage, style = MaterialTheme.typography.bodySmall)
                KeyValueRow("Chemin su", root.suPath ?: "Non trouvé")
                KeyValueRow("Version", root.versionInfo.ifBlank { "—" })
                KeyValueRow("SELinux", root.selinuxMode)
                Button(onClick = onProbeRoot, modifier = Modifier.testTag("root_probe_btn")) {
                    Text("Vérifier Root (su)")
                }
            }
        }

        item {
            AbxPanelCard {
                Text("Modules détectés (${root.modules.size})", style = MaterialTheme.typography.titleMedium)
                if (root.modules.isEmpty()) {
                    Text(
                        text = if (root.isGranted) "Aucun module dans /data/adb/modules." else "Root requis pour lister /data/adb/modules.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    root.modules.forEach { mod ->
                        Text("• $mod", style = MonoCodeStyle)
                    }
                }
            }
        }

        if (root.isGranted) {
            item {
                AbxPanelCard {
                    Text("Actions Root rapides (journalisées)", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { onRunRootDiagnosticCommand("cat /sys/class/typec/port0/data_role 2>/dev/null || ls -la /sys/class/typec") }) {
                            Text("État USB Type-C")
                        }
                        FilledTonalButton(onClick = { onRunRootDiagnosticCommand("uname -a && getenforce") }) {
                            Text("Kernel & SELinux")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ShizukuEngineScreen(
    state: AbxUiState,
    onStartViaRoot: () -> Unit,
    onStopDaemon: () -> Unit,
    onTestBinderPing: () -> Unit,
    onToggleClientAuth: (String, Boolean) -> Unit,
    onNotify: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val daemon = state.daemonStatus

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            AbxSectionHeader(
                title = "Moteur Shizuku Alternatif",
                subtitle = "Service app_process autonome + Binder IPC sans dépendre de Shizuku"
            )
        }

        item {
            AbxPanelCard(highlighted = daemon.isRunning) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (daemon.isRunning) "Démon Binder ACTIF" else "Démon Binder INACTIF",
                        style = MaterialTheme.typography.titleMedium
                    )
                    PrivilegeTierBadge(
                        if (daemon.isRunning && daemon.daemonUid == 0) PrivilegeTier.ROOT_UID0
                        else if (daemon.isRunning) PrivilegeTier.ADB_SHELL
                        else PrivilegeTier.APP_USER
                    )
                }
                Text(daemon.statusNote, style = MaterialTheme.typography.bodySmall)
                KeyValueRow("UID / PID démon", if (daemon.isRunning) "${daemon.daemonUid} / ${daemon.daemonPid}" else "—")
                KeyValueRow("Script start.sh", daemon.startScriptPath.ifBlank { "—" })

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.rootStatus.isGranted && !daemon.isRunning) {
                        Button(onClick = onStartViaRoot, modifier = Modifier.testTag("start_daemon_root_btn")) {
                            Text("Démarrer via Root")
                        }
                    }
                    if (daemon.isRunning) {
                        OutlinedButton(onClick = onStopDaemon) {
                            Text("Arrêter démon")
                        }
                    }
                    FilledTonalButton(onClick = onTestBinderPing, modifier = Modifier.testTag("test_binder_ping_btn")) {
                        Text("Ping Binder")
                    }
                }
                if (state.lastBinderTestResult.isNotBlank()) {
                    Text(state.lastBinderTestResult, style = MonoCodeStyle, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        item {
            AbxPanelCard {
                Text("Démarrage sans Root (ADB Shell)", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Exécutez cette commande depuis un PC ou un second smartphone via USB OTG :",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(daemon.adbStartCommand, style = MonoCodeStyle)
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(daemon.adbStartCommand))
                    onNotify("Commande ADB copiée dans le presse-papiers.")
                }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copier la commande")
                }
            }
        }

        item {
            AbxSectionHeader(
                title = "Applications clientes (${state.clientApps.size})",
                subtitle = "Autorisation individuelle explicite d'accès au pont Binder ABX"
            )
        }

        items(state.clientApps.take(40), key = { it.packageName }) { app ->
            AbxPanelCard(highlighted = app.requestedBridgeApi) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.appName, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "${app.packageName} (UID ${app.uid})" + if (app.requestedBridgeApi) " • API Bridge" else "",
                            style = MonoCodeStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = app.isAuthorized,
                        onCheckedChange = { onToggleClientAuth(app.packageName, it) }
                    )
                }
            }
        }
    }
}
