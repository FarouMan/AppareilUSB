package com.example.abx.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.abx.ui.AbxUiState
import com.example.abx.ui.components.AbxPanelCard
import com.example.abx.ui.components.AbxSectionHeader
import com.example.abx.ui.components.KeyValueRow
import com.example.abx.ui.components.PrivilegeTierBadge
import com.example.ui.theme.MonoCodeStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PermissionManagerScreen(
    state: AbxUiState,
    onInspectPackage: (String) -> Unit,
    onToggleTargetPermission: (String, String, Boolean) -> Unit
) {
    val context = LocalContext.current
    var pkgInput by remember(state.inspectedPackageName) {
        mutableStateOf(state.inspectedPackageName.ifBlank { context.packageName })
    }
    var notifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
    }

    val hasPrivilegedBridge = state.activeTarget != null || state.daemonStatus.isRunning || state.rootStatus.isGranted

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            AbxSectionHeader(
                title = "Permission Manager",
                subtitle = "Permissions locales d'ABX et gestion pm grant/revoke via pont ADB/Root"
            )
        }

        item {
            AbxPanelCard {
                Text("Permissions d'ABX (Application)", style = MaterialTheme.typography.titleMedium)
                KeyValueRow("USB Host", if (state.usbDiagnostics.isUsbHostFeatureSupported) "Supporté (per-device)" else "Non supporté")
                KeyValueRow("Notifications Service", if (notifGranted) "Accordée" else "Non accordée")
                if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    FilledTonalButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("Autoriser les notifications de session")
                    }
                }
            }
        }

        item {
            AbxPanelCard(highlighted = hasPrivilegedBridge) {
                Text("Inspection & Grant/Revoke d'un package", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (state.activeTarget != null) {
                        "Cible active : ${state.activeTarget!!.title} (ADB)"
                    } else if (state.daemonStatus.isRunning) {
                        "Pont local : Démon Binder (UID ${state.daemonStatus.daemonUid})"
                    } else if (state.rootStatus.isGranted) {
                        "Pont local : Root UID 0"
                    } else {
                        "Aucun pont ADB/Binder/Root actif — impossible d'accorder des permissions système sans privilèges."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = pkgInput,
                        onValueChange = { pkgInput = it },
                        label = { Text("Nom de package") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onInspectPackage(pkgInput) },
                        enabled = hasPrivilegedBridge && pkgInput.isNotBlank()
                    ) {
                        Text("Inspecter")
                    }
                }
            }
        }

        items(state.inspectedPermissions, key = { it.name }) { perm ->
            AbxPanelCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(perm.name, style = MonoCodeStyle)
                        if (perm.flags.isNotBlank()) {
                            Text(perm.flags, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Switch(
                        checked = perm.granted,
                        onCheckedChange = { grant ->
                            onToggleTargetPermission(state.inspectedPackageName, perm.name, grant)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun DeviceInfoScreen(
    state: AbxUiState,
    onRefresh: () -> Unit
) {
    var propFilter by remember { mutableStateOf("") }
    val hw = state.localHardwareInfo

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AbxSectionHeader(
                    title = "Device Information",
                    subtitle = "Matériel local & propriétés getprop de la cible ADB",
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Actualiser")
                }
            }
        }

        if (hw != null) {
            item {
                AbxPanelCard {
                    Text("Hôte local (Redmi Note 11 / Station)", style = MaterialTheme.typography.titleMedium)
                    KeyValueRow("Modèle", hw.model)
                    KeyValueRow("Codename / Board", "${hw.device} / ${hw.board}")
                    KeyValueRow("Hardware / ABI", "${hw.hardware} • ${hw.abiList}")
                    KeyValueRow("Android / Patch", "${hw.androidVersion} (API ${hw.sdkInt}) • ${hw.securityPatch}")
                    KeyValueRow("Kernel", hw.kernelRelease)
                    KeyValueRow("USB Type-C sysfs", hw.typecState)
                    KeyValueRow("Power supply USB", hw.usbPowerSupplyOnline)
                }
            }
        }

        item {
            AbxPanelCard(highlighted = state.activeTarget != null) {
                Text(
                    text = state.activeTarget?.let { "Propriétés getprop (${it.title}) — ${state.targetProps.size}" }
                        ?: "Propriétés cible (aucune session ADB active)",
                    style = MaterialTheme.typography.titleMedium
                )
                if (state.targetProps.isNotEmpty()) {
                    OutlinedTextField(
                        value = propFilter,
                        onValueChange = { propFilter = it },
                        label = { Text("Filtrer getprop") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        val matchingProps = state.targetProps.entries.filter { (k, v) ->
            propFilter.isBlank() || k.contains(propFilter, ignoreCase = true) || v.contains(propFilter, ignoreCase = true)
        }.take(60)

        items(matchingProps, key = { it.key }) { (k, v) ->
            AbxPanelCard {
                KeyValueRow(k, v)
            }
        }
    }
}

@Composable
fun SecurityCenterScreen(
    state: AbxUiState,
    onRegenerateKey: () -> Unit,
    onClearAuditLogs: () -> Unit,
    onNotify: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            AbxSectionHeader(
                title = "Security Center",
                subtitle = "Clé RSA-2048 ADB, protection Keystore et journalisation des commandes"
            )
        }

        item {
            AbxPanelCard(highlighted = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Identité RSA-2048 ADB", style = MaterialTheme.typography.titleMedium)
                }
                val key = state.keySummary
                if (key != null) {
                    KeyValueRow("Stockage clé privée", key.storageMode)
                    KeyValueRow("Taille / Format", "${key.keyBits} bits • mincrypt 524B")
                    Text("Empreinte SHA-256 :", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(key.fingerprintSha256, style = MonoCodeStyle, color = MaterialTheme.colorScheme.primary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = {
                            clipboard.setText(AnnotatedString(key.publicKeyBase64))
                            onNotify("Clé publique ADB copiée.")
                        }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copier adbkey.pub")
                        }
                        OutlinedButton(onClick = onRegenerateKey, modifier = Modifier.testTag("regen_rsa_btn")) {
                            Text("Régénérer")
                        }
                    }
                }
            }
        }

        item {
            AbxPanelCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(8.dp))
                    Text("Garanties de sécurité ABX", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "• Aucun accès silencieux : USB Host, RSA cible, Pairing SPAKE2+ et Root exigent une validation explicite.\n" +
                        "• Aucun contournement SELinux ni injection cachée.\n" +
                        "• Journalisation horodatée de toutes les opérations.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AbxSectionHeader(
                    title = "Journal d'audit (${state.auditLogs.size})",
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(onClick = onClearAuditLogs) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Effacer")
                }
            }
        }

        items(state.auditLogs.take(50), key = { it.id }) { log ->
            AbxPanelCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${timeFmt.format(Date(log.timestampMs))} • ${log.category}",
                        style = MonoCodeStyle,
                        color = if (log.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                    PrivilegeTierBadge(tier = log.tier)
                }
                Text(
                    text = "${log.target} : ${log.summary}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
fun DeveloperApiScreen(
    state: AbxUiState,
    onTestBinderPing: () -> Unit,
    onNotify: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val snippet = """
        // Client SDK ABX (via ContentProvider + IBinder)
        val uri = Uri.parse("content://com.aistudio.kernpulse.rx419m.abx.privilege")
        val res = context.contentResolver.call(uri, "get_binder", null, null)
        val binder = res?.getBinder("abx_binder")
        if (binder != null && binder.pingBinder()) {
            val data = Parcel.obtain(); val reply = Parcel.obtain()
            data.writeInterfaceToken("com.example.abx.privilege.IAbxBridge")
            data.writeString("pm list packages -3")
            binder.transact(IBinder.FIRST_CALL_TRANSACTION + 2, data, reply, 0)
            reply.readException()
            val exitCode = reply.readInt()
            val stdout = reply.readString()
        }
    """.trimIndent()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            AbxSectionHeader(
                title = "Developer API (Binder IPC)",
                subtitle = "Interface officielle permettant aux apps autorisées d'exploiter le pont ABX"
            )
        }

        item {
            AbxPanelCard(highlighted = state.daemonStatus.isRunning) {
                Text("Contrat IAbxBridge", style = MaterialTheme.typography.titleMedium)
                KeyValueRow("Authority", "com.aistudio.kernpulse.rx419m.abx.privilege")
                KeyValueRow("Descriptor", "com.example.abx.privilege.IAbxBridge")
                KeyValueRow("TX +0", "PING -> (uid: Int, pid: Int, version: String)")
                KeyValueRow("TX +1", "GET_INFO -> (uid: Int, pid: Int, selinux: String)")
                KeyValueRow("TX +2", "EXEC_SHELL(cmd) -> (exit: Int, out: String, err: String)")
                KeyValueRow("TX +3", "CHECK_CAPABILITY(cap) -> (ok: Int, note: String)")
                Button(onClick = onTestBinderPing, modifier = Modifier.testTag("dev_api_ping_btn")) {
                    Text("Tester transaction PING")
                }
                if (state.lastBinderTestResult.isNotBlank()) {
                    Text(state.lastBinderTestResult, style = MonoCodeStyle, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        item {
            AbxPanelCard {
                Text("Exemple d'intégration Kotlin", style = MaterialTheme.typography.titleMedium)
                Text(snippet, style = MonoCodeStyle)
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(snippet))
                    onNotify("Snippet SDK ABX copié.")
                }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copier l'exemple")
                }
            }
        }
    }
}
