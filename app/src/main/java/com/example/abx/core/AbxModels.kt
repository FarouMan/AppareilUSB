package com.example.abx.core

import android.hardware.usb.UsbDevice

enum class PrivilegeTier(val label: String, val uidLabel: String) {
    APP_USER("Application Android", "UID 10xxx"),
    ADB_SHELL("Privilèges ADB", "UID 2000 (shell)"),
    ROOT_UID0("Privilèges Root", "UID 0")
}

enum class AdbTransportKind(val label: String) {
    USB_OTG("USB Host OTG"),
    WIRELESS_TLS("Wi-Fi TLS"),
    WIRELESS_TCP("Wi-Fi TCP")
}

enum class AdbConnectionState(val label: String) {
    DISCONNECTED("Déconnecté"),
    AWAITING_USB_PERMISSION("Permission USB requise"),
    CONNECTING("Connexion…"),
    AWAITING_TARGET_AUTH("Confirmation RSA sur la cible…"),
    CONNECTED("Connecté"),
    ERROR("Erreur")
}

data class UsbEndpointInfo(
    val address: Int,
    val directionLabel: String,
    val typeLabel: String,
    val maxPacketSize: Int
)

data class UsbInterfaceInfo(
    val id: Int,
    val interfaceClass: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val isAdbInterface: Boolean,
    val endpoints: List<UsbEndpointInfo>
)

data class UsbDeviceSummary(
    val deviceId: Int,
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val manufacturerName: String?,
    val productName: String?,
    val serialNumber: String?,
    val hasPermission: Boolean,
    val isAdbCapable: Boolean,
    val interfaces: List<UsbInterfaceInfo>,
    val rawDevice: UsbDevice? = null
) {
    val displayTitle: String
        get() = listOfNotNull(manufacturerName?.takeIf { it.isNotBlank() }, productName?.takeIf { it.isNotBlank() })
            .joinToString(" ")
            .ifBlank { "Périphérique USB ${"%04X".format(vendorId)}:${"%04X".format(productId)}" }
}

data class UsbHostDiagnostics(
    val isUsbHostFeatureSupported: Boolean,
    val attachedDevices: List<UsbDeviceSummary>,
    val otgGuidanceMessage: String
) {
    val adbDeviceCount: Int get() = attachedDevices.count { it.isAdbCapable }
}

data class AdbTarget(
    val id: String,
    val title: String,
    val transportKind: AdbTransportKind,
    val state: AdbConnectionState,
    val banner: String = "",
    val features: Set<String> = emptySet(),
    val statusDetail: String = "",
    val hostAddress: String? = null,
    val port: Int? = null,
    val usbDeviceId: Int? = null,
    val connectedAtMs: Long = 0L
)

enum class RootSolution(val displayName: String) {
    NONE("Aucun gestionnaire Root détecté"),
    MAGISK("Magisk"),
    KERNELSU("KernelSU"),
    KERNELSU_NEXT("KernelSU Next"),
    APATCH("APatch"),
    GENERIC_SU("Binaire su générique")
}

data class RootStatus(
    val isChecked: Boolean = false,
    val isGranted: Boolean = false,
    val solution: RootSolution = RootSolution.NONE,
    val suPath: String? = null,
    val versionInfo: String = "",
    val selinuxMode: String = "Inconnu",
    val modules: List<String> = emptyList(),
    val diagnosticMessage: String = "Vérification non effectuée"
)

data class PrivilegeDaemonStatus(
    val isRunning: Boolean = false,
    val daemonUid: Int = -1,
    val daemonPid: Int = -1,
    val daemonVersion: String = "ABX-Binder-1.0",
    val seContext: String = "",
    val lastPingLatencyMs: Long? = null,
    val startScriptPath: String = "",
    val adbStartCommand: String = "",
    val statusNote: String = "Service Binder inactif"
)

data class AuthorizedClientApp(
    val packageName: String,
    val appName: String,
    val uid: Int,
    val requestedBridgeApi: Boolean,
    val isAuthorized: Boolean
)

data class WirelessServiceInfo(
    val serviceName: String,
    val serviceType: String,
    val host: String,
    val port: Int,
    val isPairingService: Boolean
)

data class SavedWirelessHost(
    val label: String,
    val host: String,
    val port: Int,
    val useTls: Boolean,
    val lastConnectedMs: Long
)

data class AuditLogEntry(
    val id: Long,
    val timestampMs: Long,
    val category: String,
    val tier: PrivilegeTier,
    val target: String,
    val summary: String,
    val success: Boolean
)

enum class LogcatLevel(val code: String, val label: String) {
    VERBOSE("V", "Verbose"),
    DEBUG("D", "Debug"),
    INFO("I", "Info"),
    WARN("W", "Warn"),
    ERROR("E", "Error")
}

data class LogcatEntry(
    val rawLine: String,
    val level: LogcatLevel,
    val tag: String,
    val message: String
)

data class RemoteFileEntry(
    val name: String,
    val mode: Int,
    val size: Long,
    val mtimeSec: Long,
    val isDirectory: Boolean
)

data class PackageSummary(
    val packageName: String,
    val apkPath: String = ""
)

data class AppPermissionEntry(
    val name: String,
    val granted: Boolean,
    val flags: String = ""
)

data class LocalHostHardwareInfo(
    val model: String,
    val device: String,
    val hardware: String,
    val board: String,
    val abiList: String,
    val androidVersion: String,
    val sdkInt: Int,
    val securityPatch: String,
    val kernelRelease: String,
    val kernelVersionLine: String,
    val typecState: String,
    val usbPowerSupplyOnline: String
)
