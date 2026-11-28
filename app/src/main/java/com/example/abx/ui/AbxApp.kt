package com.example.abx.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.abx.storage.AbxThemeMode
import com.example.abx.ui.screens.AdbDeviceManagerScreen
import com.example.abx.ui.screens.AdbTerminalScreen
import com.example.abx.ui.screens.DashboardScreen
import com.example.abx.ui.screens.DeveloperApiScreen
import com.example.abx.ui.screens.DeviceInfoScreen
import com.example.abx.ui.screens.EnginesHubScreen
import com.example.abx.ui.screens.LogcatViewerScreen
import com.example.abx.ui.screens.PermissionManagerScreen
import com.example.abx.ui.screens.RootManagerScreen
import com.example.abx.ui.screens.SecurityCenterScreen
import com.example.abx.ui.screens.ShizukuEngineScreen
import com.example.abx.ui.screens.UsbHostManagerScreen
import com.example.abx.ui.screens.WirelessDebuggingScreen
import com.example.ui.theme.AbxTheme

private data class AbxTopNavItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val topNavItems = listOf(
    AbxTopNavItem("dashboard", "Accueil", Icons.Filled.Dashboard, Icons.Outlined.Dashboard, "nav_dashboard"),
    AbxTopNavItem("usb_host", "USB OTG", Icons.Filled.Usb, Icons.Outlined.Usb, "nav_usb_host"),
    AbxTopNavItem("wireless", "Sans fil", Icons.Filled.WifiTethering, Icons.Outlined.WifiTethering, "nav_wireless"),
    AbxTopNavItem("terminal", "Terminal", Icons.Filled.Terminal, Icons.Outlined.Terminal, "nav_terminal"),
    AbxTopNavItem("engines", "Moteurs", Icons.Filled.DeveloperBoard, Icons.Outlined.DeveloperBoard, "nav_engines")
)

private val topLevelRoutes = topNavItems.map { it.route }.toSet()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AbxApp(viewModel: AbxViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val darkTheme = when (state.preferences.themeMode) {
        AbxThemeMode.DARK -> true
        AbxThemeMode.LIGHT -> false
        AbxThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    AbxTheme(
        darkTheme = darkTheme,
        dynamicColor = state.preferences.dynamicColorEnabled
    ) {
        val navController = rememberNavController()
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = navBackStackEntry?.destination?.route ?: "dashboard"
        val showBack = currentRoute !in topLevelRoutes

        val navigateTopLevel: (String) -> Unit = { route ->
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }

        val navigateAny: (String) -> Unit = { route ->
            if (route in topLevelRoutes) {
                navigateTopLevel(route)
            } else {
                navController.navigate(route) { launchSingleTop = true }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            if (showBack) {
                                IconButton(
                                    onClick = { navController.popBackStack() },
                                    modifier = Modifier.testTag("nav_back_btn")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                                }
                            }
                        },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "ABX",
                                    fontWeight = FontWeight.Bold
                                )
                                val badge = state.activeTarget?.let { "ADB: ${it.title.take(12)}" }
                                    ?: if (state.daemonStatus.isRunning) "BINDER UID ${state.daemonStatus.daemonUid}"
                                    else if (state.rootStatus.isGranted) "ROOT UID 0"
                                    else "BRIDGE READY"
                                Surface(
                                    modifier = Modifier.padding(start = 10.dp),
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { viewModel.refreshAll() },
                                modifier = Modifier.testTag("top_refresh_btn")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Actualiser l'état des moteurs")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                },
                bottomBar = {
                    if (!useRail && !showBack) {
                        NavigationBar {
                            topNavItems.forEach { item ->
                                val selected = currentRoute == item.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(item.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label
                                        )
                                    },
                                    label = { Text(item.label) },
                                    modifier = Modifier.testTag(item.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail && !showBack) {
                        NavigationRail {
                            topNavItems.forEach { item ->
                                val selected = currentRoute == item.route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(item.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label
                                        )
                                    },
                                    label = { Text(item.label) },
                                    modifier = Modifier.testTag(item.testTag)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = "dashboard",
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 880.dp)
                        ) {
                            composable("dashboard") {
                                DashboardScreen(
                                    state = state,
                                    onNavigateRoute = navigateAny,
                                    onRefreshAll = { viewModel.refreshAll() },
                                    onProbeRoot = { viewModel.probeRoot() }
                                )
                            }
                            composable("usb_host") {
                                UsbHostManagerScreen(
                                    state = state,
                                    onRefreshUsb = { viewModel.refreshAll() },
                                    onRequestPermission = { viewModel.requestUsbPermission(it) },
                                    onConnectUsb = { viewModel.connectUsbDevice(it) },
                                    onDisconnectTarget = { viewModel.disconnectTarget(it) },
                                    onOpenDeviceManager = { navigateAny("adb_device") }
                                )
                            }
                            composable("adb_device") {
                                AdbDeviceManagerScreen(
                                    state = state,
                                    onSelectTarget = { viewModel.selectTarget(it) },
                                    onDisconnectTarget = { viewModel.disconnectTarget(it) },
                                    onReloadDetails = { viewModel.loadTargetDeviceDetails() },
                                    onInstallApkUri = { viewModel.installApkFromUri(it) },
                                    onPushFileUri = { viewModel.pushFileFromUri(it) },
                                    onPullRemoteFile = { path, uri -> viewModel.pullRemoteFileToUri(path, uri) },
                                    onBrowseRemoteDir = { viewModel.listRemoteDirectory(it) },
                                    onUninstallPackage = { viewModel.uninstallTargetPackage(it) },
                                    onRebootTarget = { viewModel.rebootTarget(it) }
                                )
                            }
                            composable("wireless") {
                                WirelessDebuggingScreen(
                                    state = state,
                                    onToggleScan = { viewModel.toggleWirelessScan() },
                                    onPair = { h, p, c -> viewModel.pairWireless(h, p, c) },
                                    onConnect = { h, p, tls, lbl -> viewModel.connectWireless(h, p, tls, lbl) },
                                    onRemoveSavedHost = { h, p -> viewModel.removeSavedWirelessHost(h, p) }
                                )
                            }
                            composable("terminal") {
                                AdbTerminalScreen(
                                    state = state,
                                    onSelectMode = { viewModel.setTerminalMode(it) },
                                    onExecuteCommand = { viewModel.executeTerminalCommand(it) },
                                    onClearTerminal = { viewModel.clearTerminal() },
                                    onOpenLogcat = { navigateAny("logcat") }
                                )
                            }
                            composable("engines") {
                                EnginesHubScreen(
                                    state = state,
                                    onNavigateRoute = navigateAny,
                                    onSetThemeMode = { viewModel.setThemeMode(it) },
                                    onSetDynamicColor = { viewModel.setDynamicColor(it) }
                                )
                            }
                            composable("root_manager") {
                                RootManagerScreen(
                                    state = state,
                                    onProbeRoot = { viewModel.probeRoot() },
                                    onRunRootDiagnosticCommand = { cmd ->
                                        viewModel.setTerminalMode(TerminalRouteMode.ROOT_SU)
                                        viewModel.executeTerminalCommand(cmd)
                                        navigateTopLevel("terminal")
                                    }
                                )
                            }
                            composable("shizuku_engine") {
                                ShizukuEngineScreen(
                                    state = state,
                                    onStartViaRoot = { viewModel.startPrivilegeDaemonViaRoot() },
                                    onStopDaemon = { viewModel.stopPrivilegeDaemon() },
                                    onTestBinderPing = { viewModel.testBinderPing() },
                                    onToggleClientAuth = { pkg, auth -> viewModel.setClientPackageAuthorized(pkg, auth) },
                                    onNotify = { viewModel.notify(it) }
                                )
                            }
                            composable("permission_manager") {
                                PermissionManagerScreen(
                                    state = state,
                                    onInspectPackage = { viewModel.inspectPackagePermissions(it) },
                                    onToggleTargetPermission = { pkg, perm, grant ->
                                        viewModel.toggleTargetPermission(pkg, perm, grant)
                                    }
                                )
                            }
                            composable("logcat") {
                                LogcatViewerScreen(
                                    state = state,
                                    onStartStream = { viewModel.startLogcatStream() },
                                    onStopStream = { viewModel.stopLogcatStream() },
                                    onTogglePause = { viewModel.toggleLogcatPause() },
                                    onClear = { viewModel.clearLogcat() },
                                    onLevelChange = { viewModel.setLogcatLevel(it) },
                                    onSearchChange = { viewModel.setLogcatSearch(it) }
                                )
                            }
                            composable("device_info") {
                                DeviceInfoScreen(
                                    state = state,
                                    onRefresh = {
                                        viewModel.refreshAll()
                                        viewModel.loadTargetDeviceDetails()
                                    }
                                )
                            }
                            composable("security_center") {
                                SecurityCenterScreen(
                                    state = state,
                                    onRegenerateKey = { viewModel.regenerateRsaKey() },
                                    onClearAuditLogs = { viewModel.clearAuditLogs() },
                                    onNotify = { viewModel.notify(it) }
                                )
                            }
                            composable("developer_api") {
                                DeveloperApiScreen(
                                    state = state,
                                    onTestBinderPing = { viewModel.testBinderPing() },
                                    onNotify = { viewModel.notify(it) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
