package com.example.abx.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.abx.core.PrivilegeTier
import com.example.abx.ui.AbxUiState
import com.example.abx.ui.components.AbxPanelCard
import com.example.abx.ui.components.AbxSectionHeader
import com.example.abx.ui.components.KeyValueRow
import com.example.abx.ui.components.PrivilegeTierBadge
import com.example.abx.ui.components.StatusCapabilityTile

@Composable
fun DashboardScreen(
    state: AbxUiState,
    onNavigateRoute: (String) -> Unit,
    onRefreshAll: () -> Unit,
    onProbeRoot: () -> Unit
) {
    val activeTarget = state.activeTarget
    val usbDiag = state.usbDiagnostics

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            // Hero Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .clip(MaterialTheme.shapes.large)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_abx_bridge_hero_1795843465493),
                    contentDescription = "Android Bridge X USB OTG & ADB Hardware Bridge",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.15f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(16.dp)
                ) {
                    Text(
                        text = "ANDROID BRIDGE X",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Your Android. Your Control. Your Bridge.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        item {
            AbxSectionHeader(
                title = "État réel des moteurs",
                subtitle = "Vérification matérielle et protocolaire en direct — aucun indicateur simulé"
            )
        }

        // Grille 2x3 des 6 indicateurs obligatoires du Dashboard
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatusCapabilityTile(
                        title = "USB Host OTG",
                        value = if (usbDiag.isUsbHostFeatureSupported) "Disponible" else "Indisponible",
                        isActive = usbDiag.isUsbHostFeatureSupported,
                        icon = Icons.Filled.Usb,
                        onClick = { onNavigateRoute("usb_host") },
                        modifier = Modifier.weight(1f).testTag("tile_usb_host")
                    )
                    StatusCapabilityTile(
                        title = "Appareils USB",
                        value = "${usbDiag.attachedDevices.size} détecté(s) • ${usbDiag.adbDeviceCount} ADB",
                        isActive = usbDiag.adbDeviceCount > 0,
                        icon = Icons.Filled.DeveloperBoard,
                        onClick = { onNavigateRoute("usb_host") },
                        modifier = Modifier.weight(1f).testTag("tile_usb_devices")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatusCapabilityTile(
                        title = "Sessions ADB",
                        value = activeTarget?.title ?: "${state.targets.size} active(s)",
                        isActive = activeTarget != null,
                        icon = Icons.Filled.Dns,
                        onClick = { onNavigateRoute("adb_device") },
                        modifier = Modifier.weight(1f).testTag("tile_adb_status")
                    )
                    StatusCapabilityTile(
                        title = "Moteur Root",
                        value = if (state.rootStatus.isGranted) {
                            "${state.rootStatus.solution.displayName} (UID 0)"
                        } else {
                            "Non actif (mode sans root)"
                        },
                        isActive = state.rootStatus.isGranted,
                        icon = Icons.Filled.AdminPanelSettings,
                        onClick = { onNavigateRoute("root_manager") },
                        modifier = Modifier.weight(1f).testTag("tile_root_status")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatusCapabilityTile(
                        title = "Service Binder",
                        value = if (state.daemonStatus.isRunning) {
                            "Actif • UID ${state.daemonStatus.daemonUid}"
                        } else {
                            "Inactif"
                        },
                        isActive = state.daemonStatus.isRunning,
                        icon = Icons.Filled.Layers,
                        onClick = { onNavigateRoute("shizuku_engine") },
                        modifier = Modifier.weight(1f).testTag("tile_binder_status")
                    )
                    StatusCapabilityTile(
                        title = "Wireless mDNS",
                        value = if (state.isWirelessScanning) {
                            "Scan actif (${state.wirelessServices.size})"
                        } else {
                            "${state.wirelessServices.size} service(s)"
                        },
                        isActive = state.isWirelessScanning || state.wirelessServices.isNotEmpty(),
                        icon = Icons.Filled.WifiTethering,
                        onClick = { onNavigateRoute("wireless") },
                        modifier = Modifier.weight(1f).testTag("tile_wireless_status")
                    )
                }
            }
        }

        item {
            AbxPanelCard(highlighted = activeTarget != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Séparation des privilèges",
                        style = MaterialTheme.typography.titleMedium
                    )
                    PrivilegeTierBadge(
                        tier = when {
                            activeTarget != null || state.daemonStatus.isRunning -> PrivilegeTier.ADB_SHELL
                            state.rootStatus.isGranted -> PrivilegeTier.ROOT_UID0
                            else -> PrivilegeTier.APP_USER
                        }
                    )
                }
                Text(
                    text = if (activeTarget != null) {
                        "Cible active : ${activeTarget.title} (${activeTarget.transportKind.label}). ${activeTarget.statusDetail}"
                    } else {
                        usbDiag.otgGuidanceMessage
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onNavigateRoute("usb_host") },
                        modifier = Modifier.testTag("dash_open_usb_btn")
                    ) {
                        Icon(Icons.Filled.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mode USB Host")
                    }
                    FilledTonalButton(
                        onClick = { onNavigateRoute("terminal") },
                        modifier = Modifier.testTag("dash_open_term_btn")
                    ) {
                        Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Terminal")
                    }
                }
            }
        }

        item {
            val hw = state.localHardwareInfo
            AbxPanelCard {
                Text(
                    text = "Station hôte locale",
                    style = MaterialTheme.typography.titleMedium
                )
                if (hw != null) {
                    KeyValueRow("Appareil", "${hw.model} (${hw.device})")
                    KeyValueRow("SoC / ABI", "${hw.board} • ${hw.abiList}")
                    KeyValueRow("Android / SDK", "Android ${hw.androidVersion} (API ${hw.sdkInt})")
                    KeyValueRow("Noyau Linux", hw.kernelRelease)
                    KeyValueRow("Empreinte RSA ADB", state.keySummary?.fingerprintSha256?.take(29)?.plus("…") ?: "Génération…")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onRefreshAll, modifier = Modifier.testTag("dash_refresh_btn")) {
                        Text("Actualiser sondes")
                    }
                    OutlinedButton(onClick = onProbeRoot, modifier = Modifier.testTag("dash_probe_root_btn")) {
                        Text("Tester Root")
                    }
                    OutlinedButton(onClick = { onNavigateRoute("security_center") }) {
                        Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clés RSA")
                    }
                }
            }
        }
    }
}
