package com.example.abx.ui.screens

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.abx.ui.AbxUiState
import com.example.abx.ui.components.AbxPanelCard
import com.example.abx.ui.components.AbxSectionHeader
import com.example.ui.theme.MonoCodeStyle

@Composable
fun WirelessDebuggingScreen(
    state: AbxUiState,
    onToggleScan: () -> Unit,
    onPair: (String, Int, String) -> Unit,
    onConnect: (String, Int, Boolean, String) -> Unit,
    onRemoveSavedHost: (String, Int) -> Unit
) {
    var pairHost by remember { mutableStateOf("") }
    var pairPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }

    var connectHost by remember { mutableStateOf("") }
    var connectPort by remember { mutableStateOf("5555") }
    var connectTls by remember { mutableStateOf(true) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AbxSectionHeader(
                    title = "Wireless Debugging",
                    subtitle = "mDNS (_adb-tls-pairing / _adb-tls-connect), SPAKE2+ & TLS 1.3",
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onToggleScan,
                    modifier = Modifier.testTag("wireless_scan_btn")
                ) {
                    Icon(Icons.Filled.WifiFind, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.isWirelessScanning) "Arrêter" else "Scanner")
                }
            }
        }

        item {
            AbxPanelCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.WifiTethering,
                        contentDescription = null,
                        tint = if (state.isWirelessScanning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(state.wirelessScanStatus, style = MaterialTheme.typography.bodyMedium)
                }
                if (state.isPairingInProgress) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        if (state.wirelessServices.isNotEmpty()) {
            item {
                AbxSectionHeader(
                    title = "Services mDNS détectés",
                    subtitle = "Appuyez pour préremplir le pairing ou vous connecter directement"
                )
            }
            items(state.wirelessServices, key = { "${it.serviceName}_${it.port}_${it.isPairingService}" }) { svc ->
                AbxPanelCard(highlighted = !svc.isPairingService) {
                    Text(svc.serviceName, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "${svc.host}:${svc.port} • ${if (svc.isPairingService) "Pairing SPAKE2+" else "Connexion TLS"}",
                        style = MonoCodeStyle,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (svc.isPairingService) {
                            FilledTonalButton(onClick = {
                                pairHost = svc.host
                                pairPort = svc.port.toString()
                            }) {
                                Text("Préremplir Pairing")
                            }
                        } else {
                            Button(onClick = {
                                onConnect(svc.host, svc.port, true, svc.serviceName)
                            }) {
                                Text("Connecter TLS")
                            }
                        }
                    }
                }
            }
        }

        // Pairing par code 6 chiffres
        item {
            AbxPanelCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Pairing par code (Android 11+)", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "Ouvrez Options développeur > Débogage sans fil > Associer l'appareil avec un code d'association.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = pairHost,
                        onValueChange = { pairHost = it },
                        label = { Text("IP (ou 127.0.0.1)") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = pairPort,
                        onValueChange = { pairPort = it },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = pairCode,
                    onValueChange = { if (it.length <= 6) pairCode = it },
                    label = { Text("Code à 6 chiffres") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("wireless_pair_code_input")
                )
                Button(
                    onClick = {
                        val p = pairPort.toIntOrNull() ?: 0
                        onPair(pairHost, p, pairCode)
                    },
                    enabled = !state.isPairingInProgress && pairHost.isNotBlank() && pairPort.isNotBlank() && pairCode.length == 6,
                    modifier = Modifier.testTag("wireless_pair_btn")
                ) {
                    Text("Lancer Pairing SPAKE2+")
                }
            }
        }

        // Connexion manuelle TLS / TCP
        item {
            AbxPanelCard {
                Text("Connexion ADB TCP/TLS", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = connectHost,
                        onValueChange = { connectHost = it },
                        label = { Text("Adresse IP") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = connectPort,
                        onValueChange = { connectPort = it },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Utiliser TLS 1.3 (Android 11+)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = connectTls, onCheckedChange = { connectTls = it })
                }
                Button(
                    onClick = {
                        val p = connectPort.toIntOrNull() ?: 5555
                        onConnect(connectHost, p, connectTls, "$connectHost:$p")
                    },
                    enabled = connectHost.isNotBlank(),
                    modifier = Modifier.testTag("wireless_connect_btn")
                ) {
                    Text("Connecter")
                }
            }
        }

        if (state.preferences.savedWirelessHosts.isNotEmpty()) {
            item {
                AbxSectionHeader(title = "Historique des connexions")
            }
            items(state.preferences.savedWirelessHosts, key = { "${it.host}:${it.port}" }) { saved ->
                AbxPanelCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(saved.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${saved.host}:${saved.port} • ${if (saved.useTls) "TLS" else "TCP"}",
                                style = MonoCodeStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row {
                            OutlinedButton(onClick = { onConnect(saved.host, saved.port, saved.useTls, saved.label) }) {
                                Text("Reconnecter")
                            }
                            IconButton(onClick = { onRemoveSavedHost(saved.host, saved.port) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Supprimer hôte")
                            }
                        }
                    }
                }
            }
        }
    }
}
