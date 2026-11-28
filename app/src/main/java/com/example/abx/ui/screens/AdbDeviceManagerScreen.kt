package com.example.abx.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.abx.ui.AbxUiState
import com.example.abx.ui.components.AbxPanelCard
import com.example.abx.ui.components.AbxSectionHeader
import com.example.abx.ui.components.KeyValueRow
import com.example.ui.theme.MonoCodeStyle

@Composable
fun AdbDeviceManagerScreen(
    state: AbxUiState,
    onSelectTarget: (String) -> Unit,
    onDisconnectTarget: (String) -> Unit,
    onReloadDetails: () -> Unit,
    onInstallApkUri: (Uri) -> Unit,
    onPushFileUri: (Uri) -> Unit,
    onPullRemoteFile: (String, Uri) -> Unit,
    onBrowseRemoteDir: (String) -> Unit,
    onUninstallPackage: (String) -> Unit,
    onRebootTarget: (String) -> Unit
) {
    val active = state.activeTarget
    var packageSearch by remember { mutableStateOf("") }
    var pathInput by remember(state.remoteDirectory) { mutableStateOf(state.remoteDirectory) }
    var pendingPullRemotePath by remember { mutableStateOf<String?>(null) }
    var rebootConfirmMode by remember { mutableStateOf<String?>(null) }

    val apkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onInstallApkUri(uri)
    }
    val pushPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPushFileUri(uri)
    }
    val pullCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val src = pendingPullRemotePath
        if (uri != null && src != null) {
            onPullRemoteFile(src, uri)
        }
        pendingPullRemotePath = null
    }

    if (rebootConfirmMode != null) {
        val mode = rebootConfirmMode!!
        AlertDialog(
            onDismissRequest = { rebootConfirmMode = null },
            title = { Text("Confirmer le redémarrage") },
            text = { Text("Redémarrer ${active?.title ?: "la cible"} en mode ${mode.ifBlank { "Système normal" }} ?") },
            confirmButton = {
                Button(onClick = {
                    onRebootTarget(mode)
                    rebootConfirmMode = null
                }) { Text("Redémarrer") }
            },
            dismissButton = {
                TextButton(onClick = { rebootConfirmMode = null }) { Text("Annuler") }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            AbxSectionHeader(
                title = "ADB Device Manager",
                subtitle = "Gestion des cibles USB OTG & Wi-Fi : APK, paquets, transfert sync: et reboot"
            )
        }

        if (state.transferProgressText != null || state.isBusyDeviceOp) {
            item {
                AbxPanelCard(highlighted = true) {
                    Text(
                        text = state.transferProgressText ?: "Opération ADB en cours…",
                        style = MaterialTheme.typography.titleSmall
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        if (active == null) {
            item {
                AbxPanelCard {
                    Text(
                        text = "Aucune cible ADB active",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Connectez un second smartphone via USB Host OTG ou via Wireless Debugging pour administrer ses applications, propriétés et fichiers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            item {
                AbxPanelCard(highlighted = true) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(active.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${active.transportKind.label} • ${active.statusDetail}",
                                style = MonoCodeStyle,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = onReloadDetails) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Recharger cible")
                        }
                    }

                    if (state.targets.size > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.targets.forEach { t ->
                                OutlinedButton(onClick = { onSelectTarget(t.id) }) {
                                    Text(t.title.take(14))
                                }
                            }
                        }
                    }

                    val props = state.targetProps
                    if (props.isNotEmpty()) {
                        KeyValueRow("Modèle", props["ro.product.model"] ?: active.title)
                        KeyValueRow("Android / SDK", "${props["ro.build.version.release"] ?: "?"} (SDK ${props["ro.build.version.sdk"] ?: "?"})")
                        KeyValueRow("ABI", props["ro.product.cpu.abi"] ?: "?")
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { apkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
                            modifier = Modifier.testTag("adb_install_apk_btn")
                        ) {
                            Icon(Icons.Filled.Android, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Installer APK")
                        }
                        FilledTonalButton(
                            onClick = { pushPicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.testTag("adb_push_file_btn")
                        ) {
                            Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Envoyer fichier")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { rebootConfirmMode = "" }) {
                            Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reboot")
                        }
                        OutlinedButton(onClick = { rebootConfirmMode = "bootloader" }) {
                            Text("Bootloader")
                        }
                        OutlinedButton(onClick = { rebootConfirmMode = "recovery" }) {
                            Text("Recovery")
                        }
                        TextButton(onClick = { onDisconnectTarget(active.id) }) {
                            Text("Déconnecter")
                        }
                    }
                }
            }

            // Explorateur sync: distant
            item {
                AbxPanelCard {
                    Text("Transfert de fichiers ADB (sync:)", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = pathInput,
                            onValueChange = { pathInput = it },
                            label = { Text("Répertoire cible") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(onClick = { onBrowseRemoteDir(pathInput) }) {
                            Text("Ouvrir")
                        }
                    }
                }
            }

            items(state.remoteFiles.take(30), key = { "file_${it.name}" }) { entry ->
                val fullPath = "${state.remoteDirectory.trimEnd('/')}/${entry.name}"
                AbxPanelCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = entry.isDirectory) { onBrowseRemoteDir(fullPath) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.InsertDriveFile,
                                contentDescription = null,
                                tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(entry.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = if (entry.isDirectory) "Dossier" else "${entry.size} octets",
                                    style = MonoCodeStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (!entry.isDirectory) {
                            IconButton(onClick = {
                                pendingPullRemotePath = fullPath
                                pullCreator.launch(entry.name)
                            }) {
                                Icon(Icons.Filled.Download, contentDescription = "Télécharger ${entry.name}")
                            }
                        }
                    }
                }
            }

            // Applications installées sur la cible
            item {
                AbxPanelCard {
                    Text(
                        text = "Applications tierces sur cible (${state.targetPackages.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    OutlinedTextField(
                        value = packageSearch,
                        onValueChange = { packageSearch = it },
                        label = { Text("Filtrer par package") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            val filteredPkgs = state.targetPackages.filter {
                packageSearch.isBlank() || it.packageName.contains(packageSearch, ignoreCase = true)
            }.take(40)

            items(filteredPkgs, key = { "pkg_${it.packageName}" }) { pkg ->
                AbxPanelCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pkg.packageName, style = MaterialTheme.typography.bodyMedium)
                            if (pkg.apkPath.isNotEmpty()) {
                                Text(
                                    text = pkg.apkPath,
                                    style = MonoCodeStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = { onUninstallPackage(pkg.packageName) }) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Désinstaller ${pkg.packageName}",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}
