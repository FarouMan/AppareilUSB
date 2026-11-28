package com.example.abx.ui.screens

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
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.abx.core.AdbConnectionState
import com.example.abx.core.UsbDeviceSummary
import com.example.abx.ui.AbxUiState
import com.example.abx.ui.components.AbxPanelCard
import com.example.abx.ui.components.AbxSectionHeader
import com.example.abx.ui.components.KeyValueRow
import com.example.ui.theme.MonoCodeStyle

@Composable
fun UsbHostManagerScreen(
    state: AbxUiState,
    onRefreshUsb: () -> Unit,
    onRequestPermission: (Int) -> Unit,
    onConnectUsb: (Int) -> Unit,
    onDisconnectTarget: (String) -> Unit,
    onOpenDeviceManager: () -> Unit
) {
    val diag = state.usbDiagnostics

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
                    title = "USB Host ADB (OTG)",
                    subtitle = "Protocole USB Bulk direct via UsbManager • Class 0xFF / SubClass 0x42 / Proto 0x01",
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onRefreshUsb,
                    modifier = Modifier.testTag("usb_scan_btn")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Scanner bus USB", modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scanner")
                }
            }
        }

        if (state.connectingStatusMessage != null) {
            item {
                AbxPanelCard(highlighted = true) {
                    Text(
                        text = state.connectingStatusMessage,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        item {
            AbxPanelCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (diag.isUsbHostFeatureSupported) Icons.Filled.Usb else Icons.Filled.Warning,
                        contentDescription = null,
                        tint = if (diag.isUsbHostFeatureSupported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (diag.isUsbHostFeatureSupported) {
                            "Matériel USB Host supporté • ${diag.attachedDevices.size} périphérique(s)"
                        } else {
                            "USB Host non pris en charge par cet appareil"
                        },
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                Text(
                    text = diag.otgGuidanceMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Text(
                        text = "Checklist Redmi Note 11 (spes) :\n" +
                            "1. Activez Connexion OTG (Paramètres > Paramètres supplémentaires).\n" +
                            "2. Utilisez un adaptateur USB-C OTG côté Redmi (force le rôle Host DFP).\n" +
                            "3. Sur le 2e smartphone : Débogage USB activé + mode Transfert de fichiers.\n" +
                            "4. Si la cible tire >500mA au branchement, intercalez un hub OTG alimenté.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        if (diag.attachedDevices.isEmpty()) {
            item {
                AbxPanelCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Cable,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Aucun périphérique USB détecté sur le bus OTG",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "Branchez le smartphone cible avec un câble OTG puis appuyez sur Scanner.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(diag.attachedDevices, key = { it.deviceId }) { dev ->
                val targetId = "usb:${dev.deviceId}"
                val activeTarget = state.targets.firstOrNull { it.id == targetId && it.state == AdbConnectionState.CONNECTED }
                UsbDeviceCard(
                    device = dev,
                    isConnected = activeTarget != null,
                    onRequestPermission = { onRequestPermission(dev.deviceId) },
                    onConnect = { onConnectUsb(dev.deviceId) },
                    onDisconnect = { onDisconnectTarget(targetId) },
                    onManage = onOpenDeviceManager
                )
            }
        }
    }
}

@Composable
private fun UsbDeviceCard(
    device: UsbDeviceSummary,
    isConnected: Boolean,
    onRequestPermission: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onManage: () -> Unit
) {
    AbxPanelCard(highlighted = device.isAdbCapable || isConnected) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "VID:PID ${"%04X".format(device.vendorId)}:${"%04X".format(device.productId)} • ${device.deviceName}",
                    style = MonoCodeStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isConnected) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("ADB ACTIF", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        KeyValueRow("Interface ADB (FF/42/01)", if (device.isAdbCapable) "Détectée" else "Absente")
        KeyValueRow("Permission USB Android", if (device.hasPermission) "Accordée" else "Non accordée")
        device.serialNumber?.let { KeyValueRow("N° de série", it) }

        device.interfaces.forEach { intf ->
            val eps = intf.endpoints.joinToString(", ") { "${it.typeLabel}-${it.directionLabel}(${it.maxPacketSize}B)" }
            Text(
                text = "IF#${intf.id} cls=0x${intf.interfaceClass.toString(16)} sub=0x${intf.interfaceSubclass.toString(16)} proto=0x${intf.interfaceProtocol.toString(16)}" +
                    (if (intf.isAdbInterface) " [ADB]" else "") + " -> $eps",
                style = MonoCodeStyle,
                color = if (intf.isAdbInterface) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!device.hasPermission) {
                FilledTonalButton(
                    onClick = onRequestPermission,
                    modifier = Modifier.testTag("usb_perm_btn_${device.deviceId}")
                ) {
                    Icon(Icons.Filled.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Autoriser USB")
                }
            }
            if (device.isAdbCapable && !isConnected) {
                Button(
                    onClick = onConnect,
                    modifier = Modifier.testTag("usb_connect_btn_${device.deviceId}")
                ) {
                    Text("Connecter ADB")
                }
            }
            if (isConnected) {
                Button(onClick = onManage) {
                    Text("Gérer l'appareil")
                }
                OutlinedButton(onClick = onDisconnect) {
                    Text("Déconnecter")
                }
            }
        }
    }
}
