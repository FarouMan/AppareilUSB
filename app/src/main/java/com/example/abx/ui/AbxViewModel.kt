package com.example.abx.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.abx.core.AdbConnectionState
import com.example.abx.core.AdbTarget
import com.example.abx.core.AppPermissionEntry
import com.example.abx.core.AuditLogEntry
import com.example.abx.core.AuditLogger
import com.example.abx.core.AuthorizedClientApp
import com.example.abx.core.LocalHostHardwareInfo
import com.example.abx.core.LogcatEntry
import com.example.abx.core.LogcatLevel
import com.example.abx.core.PackageSummary
import com.example.abx.core.PrivilegeDaemonStatus
import com.example.abx.core.PrivilegeTier
import com.example.abx.core.RemoteFileEntry
import com.example.abx.core.RootStatus
import com.example.abx.core.SavedWirelessHost
import com.example.abx.core.UsbHostDiagnostics
import com.example.abx.core.WirelessServiceInfo
import com.example.abx.device.DeviceOperationsManager
import com.example.abx.privilege.PrivilegeEngineManager
import com.example.abx.root.RootEngine
import com.example.abx.security.AdbKeyManager
import com.example.abx.security.AdbRsaKeySummary
import com.example.abx.storage.AbxPreferencesRepository
import com.example.abx.storage.AbxThemeMode
import com.example.abx.storage.AbxUserPreferences
import com.example.abx.usb.UsbEvent
import com.example.abx.usb.UsbHostController
import com.example.abx.wireless.WirelessAdbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TerminalRouteMode(val label: String) {
    AUTO_ACTIVE("Auto (Cible active)"),
    ADB_TARGET("Session ADB active"),
    BINDER_DAEMON("Démon Binder ABX"),
    ROOT_SU("Shell Root (su)"),
    LOCAL_SH("Shell local (non privilégié)")
}

data class TerminalLine(
    val id: Long,
    val prompt: String,
    val output: String,
    val isError: Boolean,
    val tier: PrivilegeTier
)

data class AbxUiState(
    val preferences: AbxUserPreferences = AbxUserPreferences(),
    val usbDiagnostics: UsbHostDiagnostics = UsbHostDiagnostics(
        isUsbHostFeatureSupported = false,
        attachedDevices = emptyList(),
        otgGuidanceMessage = "Initialisation USB Host…"
    ),
    val targets: List<AdbTarget> = emptyList(),
    val selectedTargetId: String? = null,
    val connectingStatusMessage: String? = null,
    val rootStatus: RootStatus = RootStatus(),
    val daemonStatus: PrivilegeDaemonStatus = PrivilegeDaemonStatus(),
    val clientApps: List<AuthorizedClientApp> = emptyList(),
    val wirelessServices: List<WirelessServiceInfo> = emptyList(),
    val isWirelessScanning: Boolean = false,
    val wirelessScanStatus: String = "Découverte inactive",
    val isPairingInProgress: Boolean = false,
    val keySummary: AdbRsaKeySummary? = null,
    val auditLogs: List<AuditLogEntry> = emptyList(),
    val localHardwareInfo: LocalHostHardwareInfo? = null,
    val targetProps: Map<String, String> = emptyMap(),
    val targetPackages: List<PackageSummary> = emptyList(),
    val inspectedPackageName: String = "",
    val inspectedPermissions: List<AppPermissionEntry> = emptyList(),
    val remoteDirectory: String = "/sdcard",
    val remoteFiles: List<RemoteFileEntry> = emptyList(),
    val transferProgressText: String? = null,
    val isBusyDeviceOp: Boolean = false,
    val terminalMode: TerminalRouteMode = TerminalRouteMode.AUTO_ACTIVE,
    val terminalHistory: List<TerminalLine> = emptyList(),
    val logcatLines: List<LogcatEntry> = emptyList(),
    val isLogcatStreaming: Boolean = false,
    val isLogcatPaused: Boolean = false,
    val logcatMinLevel: LogcatLevel = LogcatLevel.VERBOSE,
    val logcatSearch: String = "",
    val lastBinderTestResult: String = ""
) {
    val activeTarget: AdbTarget?
        get() = targets.firstOrNull { it.id == selectedTargetId && it.state == AdbConnectionState.CONNECTED }
            ?: targets.firstOrNull { it.state == AdbConnectionState.CONNECTED }
}

class AbxViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val auditLogger = AuditLogger(appContext)
    private val keyManager = AdbKeyManager(appContext)
    private val prefsRepo = AbxPreferencesRepository(appContext)
    private val usbController = UsbHostController(appContext)
    private val rootEngine = RootEngine()
    private val wirelessManager = WirelessAdbManager(appContext, keyManager)
    private val privilegeManager = PrivilegeEngineManager(appContext, rootEngine)
    private val deviceOps = DeviceOperationsManager(
        context = appContext,
        keyManager = keyManager,
        usbController = usbController,
        wirelessManager = wirelessManager,
        rootEngine = rootEngine,
        auditLogger = auditLogger
    )

    private val _uiState = MutableStateFlow(AbxUiState())
    val uiState: StateFlow<AbxUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private var logcatJob: Job? = null
    private var terminalLineSeq = 1L

    init {
        usbController.startMonitoring()
        observeFlows()
        initializeEngines()
    }

    private fun observeFlows() {
        viewModelScope.launch {
            prefsRepo.preferencesFlow.collect { prefs ->
                _uiState.update { it.copy(preferences = prefs) }
                refreshClientApps(prefs.authorizedClientPackages)
            }
        }
        viewModelScope.launch {
            usbController.diagnostics.collect { diag ->
                _uiState.update { it.copy(usbDiagnostics = diag) }
            }
        }
        viewModelScope.launch {
            usbController.events.collect { ev ->
                when (ev) {
                    is UsbEvent.Attached -> {
                        val sel = usbController.findAdbSelection(ev.device)
                        if (sel != null) {
                            notify("Cible ADB USB détectée (${ev.device.productName ?: ev.device.deviceName})")
                        }
                    }
                    is UsbEvent.Detached -> {
                        val id = "usb:${ev.device.deviceId}"
                        if (deviceOps.getSession(id) != null) {
                            deviceOps.disconnectTarget(id)
                            removeTarget(id)
                            notify("Périphérique USB débranché : session fermée proprement.")
                        }
                    }
                    is UsbEvent.PermissionResult -> {
                        val dev = ev.device
                        if (ev.granted && dev != null) {
                            notify("Permission USB accordée.")
                            connectUsbDevice(dev.deviceId)
                        } else {
                            notify("Permission USB refusée.")
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            wirelessManager.discoveredServices.collect { list ->
                _uiState.update { it.copy(wirelessServices = list) }
            }
        }
        viewModelScope.launch {
            wirelessManager.isScanning.collect { scanning ->
                _uiState.update { it.copy(isWirelessScanning = scanning) }
            }
        }
        viewModelScope.launch {
            wirelessManager.scanStatus.collect { msg ->
                _uiState.update { it.copy(wirelessScanStatus = msg) }
            }
        }
        viewModelScope.launch {
            auditLogger.entries.collect { logs ->
                _uiState.update { it.copy(auditLogs = logs) }
            }
        }
    }

    private fun initializeEngines() {
        viewModelScope.launch {
            val hw = deviceOps.readLocalHostHardwareInfo()
            val keySummary = withContext(Dispatchers.IO) { keyManager.getSummary() }
            val daemon = withContext(Dispatchers.IO) { privilegeManager.probeDaemonStatus() }
            _uiState.update {
                it.copy(
                    localHardwareInfo = hw,
                    keySummary = keySummary,
                    daemonStatus = daemon
                )
            }
            probeRoot()
        }
    }

    fun refreshAll() {
        usbController.refresh()
        viewModelScope.launch {
            val hw = deviceOps.readLocalHostHardwareInfo()
            val daemon = withContext(Dispatchers.IO) { privilegeManager.probeDaemonStatus() }
            val keySummary = withContext(Dispatchers.IO) { keyManager.getSummary() }
            _uiState.update {
                it.copy(localHardwareInfo = hw, daemonStatus = daemon, keySummary = keySummary)
            }
            probeRoot()
        }
    }

    // --- USB HOST & ADB ---

    fun requestUsbPermission(deviceId: Int) {
        val dev = usbController.diagnostics.value.attachedDevices
            .firstOrNull { it.deviceId == deviceId }?.rawDevice
        if (dev == null) {
            notify("Périphérique USB introuvable.")
            return
        }
        auditLogger.record("USB_PERMISSION", PrivilegeTier.APP_USER, dev.deviceName, "Demande permission USB Host", true)
        usbController.requestPermission(dev)
    }

    fun connectUsbDevice(deviceId: Int) {
        val summary = usbController.diagnostics.value.attachedDevices.firstOrNull { it.deviceId == deviceId }
        if (summary != null && !summary.hasPermission) {
            requestUsbPermission(deviceId)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(connectingStatusMessage = "Négociation USB Host ADB…") }
            val res = deviceOps.connectUsbTarget(
                deviceId = deviceId,
                onStatusUpdate = { _, msg ->
                    _uiState.update { it.copy(connectingStatusMessage = msg) }
                },
                onDisconnected = { id, reason ->
                    removeTarget(id)
                    notify("Session USB fermée : ${reason ?: "déconnectée"}")
                }
            )
            _uiState.update { it.copy(connectingStatusMessage = null) }
            res.onSuccess { (target, _) ->
                upsertTarget(target)
                notify("Connecté en USB Host ADB : ${target.title}")
                loadTargetDeviceDetails(target.id)
            }.onFailure { err ->
                notify("Échec USB ADB : ${err.message}")
            }
        }
    }

    fun selectTarget(targetId: String) {
        _uiState.update { it.copy(selectedTargetId = targetId) }
        loadTargetDeviceDetails(targetId)
    }

    fun disconnectTarget(targetId: String) {
        deviceOps.disconnectTarget(targetId)
        removeTarget(targetId)
        notify("Cible déconnectée.")
    }

    // --- WIRELESS DEBUGGING ---

    fun toggleWirelessScan() {
        if (_uiState.value.isWirelessScanning) {
            wirelessManager.stopDiscovery()
        } else {
            wirelessManager.startDiscovery()
        }
    }

    fun pairWireless(host: String, port: Int, pairingCode: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isPairingInProgress = true) }
            val res = wirelessManager.pairWithCode(host, port, pairingCode)
            _uiState.update { it.copy(isPairingInProgress = false) }
            res.onSuccess {
                auditLogger.record("WIRELESS_PAIR", PrivilegeTier.ADB_SHELL, "$host:$port", "Pairing SPAKE2+ TLS réussi", true)
                notify("Pairing Wi-Fi réussi ! Connectez maintenant le port _adb-tls-connect._tcp.")
            }.onFailure { err ->
                auditLogger.record("WIRELESS_PAIR", PrivilegeTier.ADB_SHELL, "$host:$port", "Échec pairing : ${err.message}", false)
                notify("Échec pairing : ${err.message}")
            }
        }
    }

    fun connectWireless(host: String, port: Int, useTls: Boolean, label: String = "$host:$port") {
        viewModelScope.launch {
            _uiState.update { it.copy(connectingStatusMessage = "Connexion Wi-Fi ADB vers $host:$port…") }
            val res = deviceOps.connectWirelessTarget(
                host = host.trim(),
                port = port,
                useTls = useTls,
                onStatusUpdate = { _, msg -> _uiState.update { it.copy(connectingStatusMessage = msg) } },
                onDisconnected = { id, reason ->
                    removeTarget(id)
                    notify("Session Wi-Fi fermée : ${reason ?: "déconnectée"}")
                }
            )
            _uiState.update { it.copy(connectingStatusMessage = null) }
            res.onSuccess { (target, _) ->
                upsertTarget(target)
                prefsRepo.saveWirelessHost(
                    SavedWirelessHost(
                        label = target.title.ifBlank { label },
                        host = host.trim(),
                        port = port,
                        useTls = useTls,
                        lastConnectedMs = System.currentTimeMillis()
                    )
                )
                notify("Connecté en Wireless ADB : ${target.title}")
                loadTargetDeviceDetails(target.id)
            }.onFailure { err ->
                notify("Échec connexion Wi-Fi : ${err.message}")
            }
        }
    }

    fun removeSavedWirelessHost(host: String, port: Int) {
        viewModelScope.launch { prefsRepo.removeWirelessHost(host, port) }
    }

    // --- TARGET OPERATIONS ---

    fun loadTargetDeviceDetails(targetId: String? = _uiState.value.activeTarget?.id) {
        val id = targetId ?: return
        val session = deviceOps.getSession(id) ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusyDeviceOp = true) }
            val props = runCatching { session.getProps() }.getOrDefault(emptyMap())
            val pkgs = runCatching { deviceOps.listTargetPackages(session, thirdPartyOnly = true) }.getOrDefault(emptyList())
            val files = runCatching { session.syncList(_uiState.value.remoteDirectory) }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    isBusyDeviceOp = false,
                    targetProps = props,
                    targetPackages = pkgs,
                    remoteFiles = files
                )
            }
        }
    }

    fun listRemoteDirectory(path: String) {
        val target = _uiState.value.activeTarget ?: return
        val session = deviceOps.getSession(target.id) ?: return
        val normalized = if (path.isBlank()) "/sdcard" else path
        viewModelScope.launch {
            _uiState.update { it.copy(isBusyDeviceOp = true, remoteDirectory = normalized) }
            runCatching { session.syncList(normalized) }
                .onSuccess { files ->
                    _uiState.update { it.copy(isBusyDeviceOp = false, remoteFiles = files) }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isBusyDeviceOp = false) }
                    notify("Erreur sync LIST : ${err.message}")
                }
        }
    }

    fun installApkFromUri(uri: Uri) {
        val target = _uiState.value.activeTarget ?: run {
            notify("Aucune cible ADB connectée.")
            return
        }
        val session = deviceOps.getSession(target.id) ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusyDeviceOp = true, transferProgressText = "Préparation APK…") }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val cr = appContext.contentResolver
                    val size = cr.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getLong(0) else -1L
                    } ?: -1L
                    val input = cr.openInputStream(uri) ?: error("Impossible de lire le fichier APK.")
                    input.use { stream ->
                        session.installApk(stream, size) { sent, total ->
                            val pct = if (total > 0) "${(sent * 100 / total)}%" else "${sent / 1024} Ko"
                            _uiState.update { it.copy(transferProgressText = "Envoi APK vers cible : $pct") }
                        }
                    }
                }
            }
            _uiState.update { it.copy(isBusyDeviceOp = false, transferProgressText = null) }
            result.onSuccess { out ->
                auditLogger.record("APK_INSTALL", PrivilegeTier.ADB_SHELL, target.title, "Installation APK : $out", out.contains("Success"))
                notify("Résultat installation : ${out.trim().ifBlank { "Terminé" }}")
                loadTargetDeviceDetails(target.id)
            }.onFailure { err ->
                auditLogger.record("APK_INSTALL", PrivilegeTier.ADB_SHELL, target.title, "Échec APK : ${err.message}", false)
                notify("Échec installation APK : ${err.message}")
            }
        }
    }

    fun pushFileFromUri(uri: Uri) {
        val target = _uiState.value.activeTarget ?: return
        val session = deviceOps.getSession(target.id) ?: return
        val dir = _uiState.value.remoteDirectory.trimEnd('/')
        viewModelScope.launch {
            _uiState.update { it.copy(isBusyDeviceOp = true, transferProgressText = "Push sync: en cours…") }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val cr = appContext.contentResolver
                    var name = "abx_upload_${System.currentTimeMillis()}"
                    var size = -1L
                    cr.query(uri, null, null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIdx >= 0) name = c.getString(nameIdx) ?: name
                            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                            if (sizeIdx >= 0) size = c.getLong(sizeIdx)
                        }
                    }
                    val remotePath = "$dir/$name"
                    val input = cr.openInputStream(uri) ?: error("Impossible d'ouvrir le fichier source.")
                    input.use { stream ->
                        session.syncPush(stream, remotePath, size) { sent, total ->
                            val pct = if (total > 0) "${(sent * 100 / total)}%" else "${sent / 1024} Ko"
                            _uiState.update { it.copy(transferProgressText = "Push $name : $pct") }
                        }
                    }
                    remotePath
                }
            }
            _uiState.update { it.copy(isBusyDeviceOp = false, transferProgressText = null) }
            result.onSuccess { path ->
                auditLogger.record("SYNC_PUSH", PrivilegeTier.ADB_SHELL, target.title, "Fichier envoyé : $path", true)
                notify("Fichier envoyé vers $path")
                listRemoteDirectory(dir)
            }.onFailure { err ->
                notify("Échec sync PUSH : ${err.message}")
            }
        }
    }

    fun pullRemoteFileToUri(remotePath: String, destinationUri: Uri) {
        val target = _uiState.value.activeTarget ?: return
        val session = deviceOps.getSession(target.id) ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusyDeviceOp = true, transferProgressText = "Récupération $remotePath…") }
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val out = appContext.contentResolver.openOutputStream(destinationUri)
                        ?: error("Impossible d'ouvrir le fichier de destination.")
                    out.use { stream ->
                        session.syncPull(remotePath, stream) { received ->
                            _uiState.update { it.copy(transferProgressText = "Récupéré : ${received / 1024} Ko") }
                        }
                    }
                }
            }
            _uiState.update { it.copy(isBusyDeviceOp = false, transferProgressText = null) }
            res.onSuccess {
                auditLogger.record("SYNC_PULL", PrivilegeTier.ADB_SHELL, target.title, "Fichier récupéré : $remotePath", true)
                notify("Fichier sauvegardé localement.")
            }.onFailure { err ->
                notify("Échec sync PULL : ${err.message}")
            }
        }
    }

    fun uninstallTargetPackage(packageName: String) {
        val target = _uiState.value.activeTarget ?: return
        val session = deviceOps.getSession(target.id) ?: return
        viewModelScope.launch {
            val res = runCatching { session.uninstallPackage(packageName) }
            res.onSuccess { out ->
                auditLogger.record("PKG_UNINSTALL", PrivilegeTier.ADB_SHELL, target.title, "Désinstallation $packageName : $out", out.contains("Success"))
                notify("Désinstallation $packageName : ${out.trim()}")
                loadTargetDeviceDetails(target.id)
            }.onFailure { err ->
                notify("Échec désinstallation : ${err.message}")
            }
        }
    }

    fun rebootTarget(mode: String) {
        val target = _uiState.value.activeTarget ?: return
        val session = deviceOps.getSession(target.id) ?: return
        viewModelScope.launch {
            auditLogger.record("REBOOT", PrivilegeTier.ADB_SHELL, target.title, "Redémarrage cible (${mode.ifBlank { "system" }})", true)
            session.reboot(mode)
            notify("Commande reboot (${mode.ifBlank { "system" }}) envoyée.")
        }
    }

    // --- TERMINAL ---

    fun setTerminalMode(mode: TerminalRouteMode) {
        _uiState.update { it.copy(terminalMode = mode) }
    }

    fun executeTerminalCommand(rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return
        viewModelScope.launch {
            val activeTarget = _uiState.value.activeTarget
            val activeSession = activeTarget?.let { deviceOps.getSession(it.id) }

            val effectiveMode = when (_uiState.value.terminalMode) {
                TerminalRouteMode.AUTO_ACTIVE -> when {
                    activeSession != null -> TerminalRouteMode.ADB_TARGET
                    _uiState.value.daemonStatus.isRunning -> TerminalRouteMode.BINDER_DAEMON
                    _uiState.value.rootStatus.isGranted -> TerminalRouteMode.ROOT_SU
                    else -> TerminalRouteMode.LOCAL_SH
                }
                else -> _uiState.value.terminalMode
            }

            data class ExecOutcome(val prompt: String, val tier: PrivilegeTier, val ok: Boolean, val output: String)

            val outcome = when (effectiveMode) {
                TerminalRouteMode.ADB_TARGET -> {
                    if (activeSession == null || activeTarget == null) {
                        ExecOutcome("adb(aucune)", PrivilegeTier.ADB_SHELL, false, "Aucune session ADB active.")
                    } else {
                        val out = runCatching { activeSession.execShellCommand(cmd) }
                        ExecOutcome(
                            prompt = "adb:${activeTarget.title}",
                            tier = PrivilegeTier.ADB_SHELL,
                            ok = out.isSuccess,
                            output = out.getOrElse { it.message ?: "Erreur ADB" }
                        )
                    }
                }
                TerminalRouteMode.BINDER_DAEMON -> {
                    val res = privilegeManager.execViaBinder(cmd)
                    res.fold(
                        onSuccess = { (code, out, err) ->
                            val combined = listOf(out, err).filter { it.isNotBlank() }.joinToString("\n")
                            ExecOutcome("binder:abx", PrivilegeTier.ADB_SHELL, code == 0, combined.ifBlank { "(exit $code)" })
                        },
                        onFailure = {
                            ExecOutcome("binder:abx", PrivilegeTier.ADB_SHELL, false, it.message ?: "Démon Binder inactif")
                        }
                    )
                }
                TerminalRouteMode.ROOT_SU -> {
                    val res = rootEngine.executeSu(cmd)
                    val combined = listOf(res.stdout, res.stderr).filter { it.isNotBlank() }.joinToString("\n")
                    ExecOutcome("root@spes", PrivilegeTier.ROOT_UID0, res.isSuccess, combined.ifBlank { "(exit ${res.exitCode})" })
                }
                TerminalRouteMode.LOCAL_SH, TerminalRouteMode.AUTO_ACTIVE -> {
                    val res = rootEngine.executeShell(cmd, preferRoot = false)
                    val combined = listOf(res.stdout, res.stderr).filter { it.isNotBlank() }.joinToString("\n")
                    ExecOutcome("local@app", PrivilegeTier.APP_USER, res.isSuccess, combined.ifBlank { "(exit ${res.exitCode})" })
                }
            }

            auditLogger.record("TERMINAL_CMD", outcome.tier, outcome.prompt, cmd, outcome.ok)
            val entry = TerminalLine(
                id = terminalLineSeq++,
                prompt = "${outcome.prompt} $ $cmd",
                output = outcome.output,
                isError = !outcome.ok,
                tier = outcome.tier
            )
            _uiState.update { state ->
                state.copy(terminalHistory = (state.terminalHistory + entry).takeLast(120))
            }
        }
    }

    fun clearTerminal() {
        _uiState.update { it.copy(terminalHistory = emptyList()) }
    }

    // --- LOGCAT ---

    fun startLogcatStream() {
        stopLogcatStream()
        val target = _uiState.value.activeTarget
        val session = target?.let { deviceOps.getSession(it.id) }
        _uiState.update { it.copy(isLogcatStreaming = true, isLogcatPaused = false) }
        logcatJob = viewModelScope.launch {
            if (session != null) {
                runCatching {
                    session.streamLogcat("-v threadtime -T 150").collect { raw ->
                        if (!_uiState.value.isLogcatPaused) {
                            appendLogcatEntry(DeviceOperationsManager.parseLogcatLine(raw))
                        }
                    }
                }.onFailure { err ->
                    notify("Flux Logcat interrompu : ${err.message}")
                }
            } else {
                // Fallback local logcat (uniquement les logs du processus ABX ou logcat si root/binder actif)
                val cmd = "logcat -d -v threadtime -T 150"
                val out = when {
                    _uiState.value.daemonStatus.isRunning -> privilegeManager.execViaBinder(cmd).getOrNull()?.second.orEmpty()
                    _uiState.value.rootStatus.isGranted -> rootEngine.executeSu(cmd).stdout
                    else -> rootEngine.executeShell(cmd, preferRoot = false).stdout
                }
                out.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                    appendLogcatEntry(DeviceOperationsManager.parseLogcatLine(line))
                }
            }
            _uiState.update { it.copy(isLogcatStreaming = false) }
        }
    }

    fun stopLogcatStream() {
        logcatJob?.cancel()
        logcatJob = null
        _uiState.update { it.copy(isLogcatStreaming = false) }
    }

    fun toggleLogcatPause() {
        _uiState.update { it.copy(isLogcatPaused = !it.isLogcatPaused) }
    }

    fun clearLogcat() {
        _uiState.update { it.copy(logcatLines = emptyList()) }
    }

    fun setLogcatLevel(level: LogcatLevel) {
        _uiState.update { it.copy(logcatMinLevel = level) }
    }

    fun setLogcatSearch(query: String) {
        _uiState.update { it.copy(logcatSearch = query) }
    }

    private fun appendLogcatEntry(entry: LogcatEntry) {
        _uiState.update { state ->
            state.copy(logcatLines = (state.logcatLines + entry).takeLast(500))
        }
    }

    // --- ROOT ENGINE ---

    fun probeRoot() {
        viewModelScope.launch {
            val status = rootEngine.probeRootStatus()
            _uiState.update { it.copy(rootStatus = status) }
        }
    }

    // --- PRIVILEGE ENGINE (SHIZUKU ALTERNATIVE) ---

    fun startPrivilegeDaemonViaRoot() {
        viewModelScope.launch {
            val res = privilegeManager.startViaRoot()
            res.onSuccess { status ->
                _uiState.update { it.copy(daemonStatus = status) }
                auditLogger.record("PRIVILEGE_DAEMON", PrivilegeTier.ROOT_UID0, "local", "Démon Binder démarré (UID ${status.daemonUid})", true)
                notify("Démon Binder ABX démarré (UID ${status.daemonUid})")
            }.onFailure { err ->
                notify("Échec démarrage démon via Root : ${err.message}")
            }
        }
    }

    fun stopPrivilegeDaemon() {
        viewModelScope.launch {
            val ok = privilegeManager.stopDaemon()
            val status = withContext(Dispatchers.IO) { privilegeManager.probeDaemonStatus() }
            _uiState.update { it.copy(daemonStatus = status) }
            if (ok) {
                auditLogger.record("PRIVILEGE_DAEMON", PrivilegeTier.ADB_SHELL, "local", "Démon Binder arrêté", true)
                notify("Démon Binder arrêté.")
            }
        }
    }

    fun testBinderPing() {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) { privilegeManager.probeDaemonStatus() }
            val cap = privilegeManager.checkCapabilityViaBinder("pm_grant_revoke")
            _uiState.update {
                it.copy(
                    daemonStatus = status,
                    lastBinderTestResult = if (status.isRunning) {
                        "PING OK • UID=${status.daemonUid} PID=${status.daemonPid} • ${status.lastPingLatencyMs}ms • pm_grant: ${cap.second}"
                    } else {
                        "Binder inactif (${status.statusNote})"
                    }
                )
            }
        }
    }

    fun setClientPackageAuthorized(packageName: String, authorized: Boolean) {
        viewModelScope.launch {
            prefsRepo.setPackageAuthorized(packageName, authorized)
            auditLogger.record(
                "CLIENT_AUTH",
                PrivilegeTier.APP_USER,
                packageName,
                if (authorized) "Accès API ABX autorisé" else "Accès API ABX révoqué",
                true
            )
        }
    }

    private fun refreshClientApps(authorizedPackages: Set<String>) {
        viewModelScope.launch {
            val list = privilegeManager.listCandidateClientApps(authorizedPackages)
            _uiState.update { it.copy(clientApps = list) }
        }
    }

    // --- PERMISSIONS MANAGER ---

    fun inspectPackagePermissions(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val session = _uiState.value.activeTarget?.let { deviceOps.getSession(it.id) }
        viewModelScope.launch {
            val entries = deviceOps.inspectPackagePermissions(pkg, session)
            _uiState.update { it.copy(inspectedPackageName = pkg, inspectedPermissions = entries) }
            if (entries.isEmpty()) {
                notify("Aucune permission inspectable (vérifiez le nom de package ou activez une session ADB/Root).")
            }
        }
    }

    fun toggleTargetPermission(packageName: String, permission: String, grant: Boolean) {
        val action = if (grant) "grant" else "revoke"
        val cmd = "pm $action '${packageName.replace("'", "")}' '${permission.replace("'", "")}'"
        val target = _uiState.value.activeTarget
        val session = target?.let { deviceOps.getSession(it.id) }

        viewModelScope.launch {
            val res = when {
                session != null -> runCatching { session.execShellCommand(cmd) }.map { PrivilegeTier.ADB_SHELL to it }
                _uiState.value.daemonStatus.isRunning -> privilegeManager.execViaBinder(cmd).map { PrivilegeTier.ADB_SHELL to (it.second + it.third) }
                _uiState.value.rootStatus.isGranted -> {
                    val r = rootEngine.executeSu(cmd)
                    if (r.isSuccess) Result.success(PrivilegeTier.ROOT_UID0 to r.stdout)
                    else Result.failure(IllegalStateException(r.stderr))
                }
                else -> Result.failure(IllegalStateException("Aucun pont ADB/Binder/Root actif."))
            }
            res.onSuccess { (tier, out) ->
                auditLogger.record("PERM_${action.uppercase()}", tier, packageName, "$permission -> $out", true)
                notify("pm $action exécuté.")
                inspectPackagePermissions(packageName)
            }.onFailure { err ->
                auditLogger.record("PERM_${action.uppercase()}", PrivilegeTier.APP_USER, packageName, "$permission refusé : ${err.message}", false)
                notify("Action impossible : ${err.message}")
            }
        }
    }

    // --- SECURITY CENTER & SETTINGS ---

    fun regenerateRsaKey() {
        viewModelScope.launch {
            val summary = withContext(Dispatchers.IO) {
                keyManager.regenerateKeyPair()
                keyManager.getSummary()
            }
            _uiState.update { it.copy(keySummary = summary) }
            auditLogger.record("RSA_KEY_REGEN", PrivilegeTier.APP_USER, "local", "Nouvelle clé RSA-2048 générée (${summary.fingerprintSha256.take(23)}…)", true)
            notify("Nouvelle clé RSA-2048 ADB générée.")
        }
    }

    fun clearAuditLogs() {
        auditLogger.clear()
        notify("Journal d'audit effacé.")
    }

    fun setThemeMode(mode: AbxThemeMode) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setDynamicColor(enabled) }
    }

    fun notify(message: String) {
        _snackbarEvents.tryEmit(message)
    }

    private fun upsertTarget(target: AdbTarget) {
        _uiState.update { state ->
            val updated = listOf(target) + state.targets.filterNot { it.id == target.id }
            state.copy(targets = updated, selectedTargetId = target.id)
        }
    }

    private fun removeTarget(targetId: String) {
        _uiState.update { state ->
            val remaining = state.targets.filterNot { it.id == targetId }
            val nextSelected = if (state.selectedTargetId == targetId) remaining.firstOrNull()?.id else state.selectedTargetId
            state.copy(targets = remaining, selectedTargetId = nextSelected)
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopLogcatStream()
        wirelessManager.stopDiscovery()
        usbController.stopMonitoring()
        deviceOps.disconnectAll()
    }
}
