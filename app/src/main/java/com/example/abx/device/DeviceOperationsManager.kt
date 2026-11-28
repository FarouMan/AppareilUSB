package com.example.abx.device

import android.content.Context
import android.os.Build
import com.example.abx.adb.AdbSession
import com.example.abx.adb.TcpAdbTransport
import com.example.abx.adb.UsbAdbTransport
import com.example.abx.core.AdbConnectionState
import com.example.abx.core.AdbTarget
import com.example.abx.core.AdbTransportKind
import com.example.abx.core.AppPermissionEntry
import com.example.abx.core.AuditLogger
import com.example.abx.core.LocalHostHardwareInfo
import com.example.abx.core.LogcatEntry
import com.example.abx.core.LogcatLevel
import com.example.abx.core.PackageSummary
import com.example.abx.core.PrivilegeTier
import com.example.abx.root.RootEngine
import com.example.abx.security.AdbKeyManager
import com.example.abx.usb.UsbHostController
import com.example.abx.wireless.WirelessAdbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class DeviceOperationsManager(
    private val context: Context,
    private val keyManager: AdbKeyManager,
    private val usbController: UsbHostController,
    private val wirelessManager: WirelessAdbManager,
    private val rootEngine: RootEngine,
    private val auditLogger: AuditLogger
) {
    private val activeSessions = ConcurrentHashMap<String, AdbSession>()

    fun getSession(targetId: String): AdbSession? =
        activeSessions[targetId]?.takeIf { it.isConnected }

    fun activeTargetIds(): Set<String> =
        activeSessions.entries.filter { it.value.isConnected }.map { it.key }.toSet()

    suspend fun connectUsbTarget(
        deviceId: Int,
        onStatusUpdate: (AdbConnectionState, String) -> Unit,
        onDisconnected: (String, String?) -> Unit
    ): Result<Pair<AdbTarget, AdbSession>> = withContext(Dispatchers.IO) {
        runCatching {
            val usbMgr = usbController.getUsbManager()
                ?: error("UsbManager indisponible sur cet appareil.")
            val device = usbMgr.deviceList.values.firstOrNull { it.deviceId == deviceId }
                ?: error("Périphérique USB #$deviceId introuvable (débranché ?).")
            if (!usbMgr.hasPermission(device)) {
                error("Permission USB non accordée pour ce périphérique.")
            }
            val selection = usbController.findAdbSelection(device)
                ?: error("Aucune interface ADB (0xFF/0x42/0x01) trouvée sur ce périphérique.")

            onStatusUpdate(AdbConnectionState.CONNECTING, "Ouverture connexion Bulk USB…")
            val connection = usbMgr.openDevice(device)
                ?: error("openDevice() a échoué — vérifiez le câble OTG.")
            if (!connection.claimInterface(selection.usbInterface, true)) {
                connection.close()
                error("claimInterface() refusé — une autre app ou MIUI occupe l'interface.")
            }

            val transport = UsbAdbTransport(
                connection = connection,
                usbInterface = selection.usbInterface,
                epIn = selection.epIn,
                epOut = selection.epOut
            )
            val session = AdbSession(transport, keyManager)
            val targetId = "usb:${device.deviceId}"

            session.onAwaitingTargetConfirmation = {
                onStatusUpdate(
                    AdbConnectionState.AWAITING_TARGET_AUTH,
                    "Confirmez la fenêtre « Autoriser le débogage USB ? » sur le téléphone cible."
                )
            }
            session.onDisconnected = { reason ->
                activeSessions.remove(targetId)
                if (activeSessions.isEmpty()) AbxForegroundService.stop(context)
                onDisconnected(targetId, reason)
            }

            try {
                session.connect(authTimeoutMs = 60_000L)
            } catch (e: Exception) {
                session.close()
                auditLogger.record(
                    category = "USB_ADB_CONNECT",
                    tier = PrivilegeTier.ADB_SHELL,
                    target = device.deviceName,
                    summary = "Échec handshake USB ADB : ${e.message}",
                    success = false
                )
                throw e
            }

            activeSessions[targetId]?.close()
            activeSessions[targetId] = session
            val parsedTitle = extractProductNameFromBanner(session.deviceBanner)
                ?: device.productName
                ?: "Appareil USB #${device.deviceId}"

            val target = AdbTarget(
                id = targetId,
                title = parsedTitle,
                transportKind = AdbTransportKind.USB_OTG,
                state = AdbConnectionState.CONNECTED,
                banner = session.deviceBanner,
                features = extractFeaturesFromBanner(session.deviceBanner),
                statusDetail = "USB Bulk IN:${selection.epIn.maxPacketSize}B / OUT:${selection.epOut.maxPacketSize}B",
                usbDeviceId = device.deviceId,
                connectedAtMs = System.currentTimeMillis()
            )
            AbxForegroundService.startOrUpdate(context, "USB Host ADB : $parsedTitle")
            auditLogger.record(
                category = "USB_ADB_CONNECT",
                tier = PrivilegeTier.ADB_SHELL,
                target = parsedTitle,
                summary = "Session USB Host ADB ouverte (${session.deviceBanner.take(80)})",
                success = true
            )
            target to session
        }
    }

    suspend fun connectWirelessTarget(
        host: String,
        port: Int,
        useTls: Boolean,
        onStatusUpdate: (AdbConnectionState, String) -> Unit,
        onDisconnected: (String, String?) -> Unit
    ): Result<Pair<AdbTarget, AdbSession>> = withContext(Dispatchers.IO) {
        runCatching {
            onStatusUpdate(AdbConnectionState.CONNECTING, "Connexion ${if (useTls) "TLS 1.3" else "TCP"} vers $host:$port…")
            val transport = if (useTls) {
                val pair = keyManager.getOrCreateKeyPair()
                val cert = wirelessManager.getOrCreateTlsCertificate()
                TcpAdbTransport.connectTls(host, port, pair, cert)
            } else {
                TcpAdbTransport.connectPlain(host, port)
            }
            val session = AdbSession(transport, keyManager)
            val targetId = "wifi:$host:$port"

            session.onAwaitingTargetConfirmation = {
                onStatusUpdate(
                    AdbConnectionState.AWAITING_TARGET_AUTH,
                    "Validez la demande RSA sur l'écran de l'appareil cible."
                )
            }
            session.onDisconnected = { reason ->
                activeSessions.remove(targetId)
                if (activeSessions.isEmpty()) AbxForegroundService.stop(context)
                onDisconnected(targetId, reason)
            }

            try {
                session.connect(authTimeoutMs = 45_000L)
            } catch (e: Exception) {
                session.close()
                auditLogger.record(
                    category = "WIRELESS_ADB",
                    tier = PrivilegeTier.ADB_SHELL,
                    target = "$host:$port",
                    summary = "Échec connexion Wi-Fi ADB : ${e.message}",
                    success = false
                )
                throw e
            }

            activeSessions[targetId]?.close()
            activeSessions[targetId] = session
            val title = extractProductNameFromBanner(session.deviceBanner) ?: "$host:$port"
            val target = AdbTarget(
                id = targetId,
                title = title,
                transportKind = if (useTls) AdbTransportKind.WIRELESS_TLS else AdbTransportKind.WIRELESS_TCP,
                state = AdbConnectionState.CONNECTED,
                banner = session.deviceBanner,
                features = extractFeaturesFromBanner(session.deviceBanner),
                statusDetail = "${if (useTls) "TLS" else "TCP"} $host:$port",
                hostAddress = host,
                port = port,
                connectedAtMs = System.currentTimeMillis()
            )
            AbxForegroundService.startOrUpdate(context, "ADB Wi-Fi : $title")
            auditLogger.record(
                category = "WIRELESS_ADB",
                tier = PrivilegeTier.ADB_SHELL,
                target = "$host:$port",
                summary = "Session Wireless ADB connectée ($title)",
                success = true
            )
            target to session
        }
    }

    fun disconnectTarget(targetId: String) {
        activeSessions.remove(targetId)?.close()
        if (activeSessions.isEmpty()) {
            AbxForegroundService.stop(context)
        }
    }

    fun disconnectAll() {
        activeSessions.values.forEach { runCatching { it.close() } }
        activeSessions.clear()
        AbxForegroundService.stop(context)
    }

    suspend fun listTargetPackages(session: AdbSession, thirdPartyOnly: Boolean = true): List<PackageSummary> {
        val flag = if (thirdPartyOnly) "-3 -f" else "-f"
        val raw = session.execShellCommand("pm list packages $flag")
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .mapNotNull { line ->
                val body = line.removePrefix("package:")
                val eq = body.lastIndexOf('=')
                if (eq > 0) {
                    PackageSummary(
                        packageName = body.substring(eq + 1).trim(),
                        apkPath = body.substring(0, eq).trim()
                    )
                } else {
                    PackageSummary(packageName = body.trim())
                }
            }
            .sortedBy { it.packageName }
            .toList()
    }

    suspend fun inspectPackagePermissions(
        packageName: String,
        session: AdbSession?
    ): List<AppPermissionEntry> {
        val cmd = "dumpsys package '${packageName.replace("'", "")}' | grep -E 'android\\.permission\\.' | head -n 80"
        val raw = if (session != null) {
            session.execShellCommand(cmd)
        } else if (rootEngine.lastStatus.isGranted) {
            rootEngine.executeSu(cmd).stdout
        } else {
            return emptyList()
        }

        val regex = Regex("""([a-zA-Z0-9_.]*permission\.[A-Za-z0-9_]+):.*granted=(true|false)(.*)""")
        val seen = linkedMapOf<String, AppPermissionEntry>()
        for (line in raw.lineSequence()) {
            val m = regex.find(line) ?: continue
            val permName = m.groupValues[1]
            val granted = m.groupValues[2] == "true"
            val flags = m.groupValues[3].trim()
            seen[permName] = AppPermissionEntry(permName, granted, flags)
        }
        return seen.values.sortedBy { it.name }
    }

    suspend fun readLocalHostHardwareInfo(): LocalHostHardwareInfo = withContext(Dispatchers.IO) {
        val kernelRel = runCatching { File("/proc/sys/kernel/osrelease").readText().trim() }
            .getOrDefault(System.getProperty("os.version") ?: "Inconnu")
        val kernelVer = runCatching { File("/proc/version").readText().trim() }.getOrDefault("")
        val typec = runCatching {
            val dir = File("/sys/class/typec")
            val entries = dir.listFiles()?.mapNotNull { port ->
                val role = runCatching { File(port, "data_role").readText().trim() }.getOrNull()
                val pwr = runCatching { File(port, "power_role").readText().trim() }.getOrNull()
                if (role != null || pwr != null) "${port.name}: data=$role power=$pwr" else null
            }.orEmpty()
            entries.joinToString(" | ").ifBlank { "Protégé SELinux (root requis pour sysfs)" }
        }.getOrDefault("Non lisible sans root")

        val usbOnline = runCatching {
            File("/sys/class/power_supply/usb/online").readText().trim()
        }.getOrDefault("Protégé")

        LocalHostHardwareInfo(
            model = "${Build.MANUFACTURER} ${Build.MODEL}",
            device = Build.DEVICE,
            hardware = Build.HARDWARE,
            board = Build.BOARD,
            abiList = Build.SUPPORTED_ABIS.joinToString(", "),
            androidVersion = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            securityPatch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Build.VERSION.SECURITY_PATCH else "N/A",
            kernelRelease = kernelRel,
            kernelVersionLine = kernelVer,
            typecState = typec,
            usbPowerSupplyOnline = usbOnline
        )
    }

    companion object {
        fun extractProductNameFromBanner(banner: String): String? {
            val tokens = banner.substringAfter("::", "").split(';')
            tokens.firstOrNull { it.startsWith("ro.product.model=") }
                ?.removePrefix("ro.product.model=")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
            tokens.firstOrNull { it.startsWith("ro.product.name=") }
                ?.removePrefix("ro.product.name=")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
            return null
        }

        fun extractFeaturesFromBanner(banner: String): Set<String> {
            for (token in banner.split(';')) {
                if (token.startsWith("features=")) {
                    return token.removePrefix("features=")
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .toSet()
                }
            }
            return emptySet()
        }

        private val logcatRegex = Regex("""^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+\d+\s+\d+\s+([VDIWEFA])\s+([^:]+):\s*(.*)$""")

        fun parseLogcatLine(rawLine: String): LogcatEntry {
            val m = logcatRegex.matchEntire(rawLine.trim())
            if (m != null) {
                val lvl = when (m.groupValues[1]) {
                    "V" -> LogcatLevel.VERBOSE
                    "D" -> LogcatLevel.DEBUG
                    "I" -> LogcatLevel.INFO
                    "W" -> LogcatLevel.WARN
                    else -> LogcatLevel.ERROR
                }
                return LogcatEntry(
                    rawLine = rawLine,
                    level = lvl,
                    tag = m.groupValues[2].trim(),
                    message = m.groupValues[3]
                )
            }
            val fallbackLvl = when {
                rawLine.contains(" E ") || rawLine.contains("FATAL", ignoreCase = true) -> LogcatLevel.ERROR
                rawLine.contains(" W ") -> LogcatLevel.WARN
                rawLine.contains(" D ") -> LogcatLevel.DEBUG
                else -> LogcatLevel.INFO
            }
            return LogcatEntry(rawLine, fallbackLvl, "system", rawLine)
        }
    }
}
