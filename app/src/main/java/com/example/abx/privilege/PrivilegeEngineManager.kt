package com.example.abx.privilege

import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import com.example.abx.core.AuthorizedClientApp
import com.example.abx.core.PrivilegeDaemonStatus
import com.example.abx.root.RootEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

class PrivilegeEngineManager(
    private val context: Context,
    private val rootEngine: RootEngine
) {
    private val startScriptFile = File(context.filesDir, "abx_start.sh")

    fun ensureStartScript(): File {
        val apkPath = context.applicationInfo.sourceDir
        val authority = "${context.packageName}.abx.privilege"
        val script = """
            #!/system/bin/sh
            # Android Bridge X (ABX) — Lanceur du démon Binder privilégié (sans root si lancé via ADB)
            APK_PATH="$apkPath"
            if [ ! -f "${'$'}APK_PATH" ]; then
              APK_PATH="$(pm path ${context.packageName} | head -n1 | cut -d: -f2)"
            fi
            export CLASSPATH="${'$'}APK_PATH"
            nohup /system/bin/app_process /system/bin com.example.abx.privilege.AbxDaemonMain "$authority" >/dev/null 2>&1 &
            echo "ABX_DAEMON_SPAWNED"
        """.trimIndent() + "\n"

        startScriptFile.writeText(script)
        startScriptFile.setReadable(true, false)
        startScriptFile.setExecutable(true, false)
        return startScriptFile
    }

    fun buildAdbShellStartCommand(): String {
        val apkPath = context.applicationInfo.sourceDir
        val authority = "${context.packageName}.abx.privilege"
        return "adb shell CLASSPATH=\"$apkPath\" /system/bin/app_process /system/bin com.example.abx.privilege.AbxDaemonMain \"$authority\" &"
    }

    fun probeDaemonStatus(): PrivilegeDaemonStatus {
        val script = ensureStartScript()
        val adbCmd = buildAdbShellStartCommand()
        val binder = AbxPrivilegeProvider.getBinder()
        if (binder == null) {
            return PrivilegeDaemonStatus(
                isRunning = false,
                startScriptPath = script.absolutePath,
                adbStartCommand = adbCmd,
                statusNote = "Démon Binder inactif. Démarrez-le via ADB (sans root) ou Root."
            )
        }

        return runCatching {
            val startNs = System.nanoTime()
            val ping = callPing(binder)
            val latencyMs = (System.nanoTime() - startNs) / 1_000_000L
            val info = callGetInfo(binder)
            PrivilegeDaemonStatus(
                isRunning = true,
                daemonUid = ping.first,
                daemonPid = ping.second,
                daemonVersion = ping.third,
                seContext = info,
                lastPingLatencyMs = latencyMs,
                startScriptPath = script.absolutePath,
                adbStartCommand = adbCmd,
                statusNote = "Binder actif • UID ${ping.first} (PID ${ping.second}) • ${latencyMs}ms"
            )
        }.getOrElse { err ->
            PrivilegeDaemonStatus(
                isRunning = false,
                startScriptPath = script.absolutePath,
                adbStartCommand = adbCmd,
                statusNote = "Binder déconnecté : ${err.message}"
            )
        }
    }

    suspend fun startViaRoot(): Result<PrivilegeDaemonStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val script = ensureStartScript()
            val res = rootEngine.executeSu("sh '${script.absolutePath}'")
            if (!res.isSuccess && !res.stdout.contains("ABX_DAEMON_SPAWNED")) {
                error(res.stderr.ifBlank { "Échec démarrage démon via Root." })
            }
            repeat(12) {
                delay(200L)
                val status = probeDaemonStatus()
                if (status.isRunning) return@runCatching status
            }
            error("Le processus app_process a démarré mais le Binder ne répond pas encore.")
        }
    }

    suspend fun execViaBinder(command: String): Result<Triple<Int, String, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val binder = AbxPrivilegeProvider.getBinder()
                    ?: error("Démon Binder ABX inactif.")
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(AbxBridgeContract.DESCRIPTOR)
                    data.writeString(command)
                    val ok = binder.transact(AbxBridgeContract.TRANSACTION_EXEC_SHELL, data, reply, 0)
                    if (!ok) error("Transaction Binder refusée.")
                    reply.readException()
                    val code = reply.readInt()
                    val out = reply.readString().orEmpty()
                    val err = reply.readString().orEmpty()
                    Triple(code, out, err)
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }
        }

    suspend fun checkCapabilityViaBinder(capability: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val binder = AbxPrivilegeProvider.getBinder()
                ?: return@withContext false to "Démon Binder inactif"
            runCatching {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(AbxBridgeContract.DESCRIPTOR)
                    data.writeString(capability)
                    binder.transact(AbxBridgeContract.TRANSACTION_CHECK_CAPABILITY, data, reply, 0)
                    reply.readException()
                    val allowed = reply.readInt() == 1
                    val note = reply.readString().orEmpty()
                    allowed to note
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }.getOrElse { false to (it.message ?: "Erreur Binder") }
        }

    suspend fun stopDaemon(): Boolean = withContext(Dispatchers.IO) {
        val binder = AbxPrivilegeProvider.getBinder() ?: return@withContext false
        runCatching {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(AbxBridgeContract.DESCRIPTOR)
                binder.transact(AbxBridgeContract.TRANSACTION_STOP, data, reply, 0)
                reply.readException()
            } finally {
                data.recycle()
                reply.recycle()
            }
            AbxPrivilegeProvider.setActiveDaemonBinder(null)
            true
        }.getOrDefault(false)
    }

    suspend fun listCandidateClientApps(authorizedPackages: Set<String>): List<AuthorizedClientApp> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val packages = runCatching {
                pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            }.getOrDefault(emptyList())

            packages.mapNotNull { pkgInfo ->
                val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
                if (pkgInfo.packageName == context.packageName) return@mapNotNull null
                val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
                val requestedBridge = perms.contains("moe.shizuku.manager.permission.API_V23") ||
                    perms.contains("com.example.abx.permission.BRIDGE_API")
                val isUserApp = (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0
                if (!requestedBridge && !isUserApp) return@mapNotNull null
                AuthorizedClientApp(
                    packageName = pkgInfo.packageName,
                    appName = appInfo.loadLabel(pm).toString(),
                    uid = appInfo.uid,
                    requestedBridgeApi = requestedBridge,
                    isAuthorized = pkgInfo.packageName in authorizedPackages
                )
            }.sortedWith(
                compareByDescending<AuthorizedClientApp> { it.requestedBridgeApi }
                    .thenByDescending { it.isAuthorized }
                    .thenBy { it.appName.lowercase() }
            )
        }

    private fun callPing(binder: IBinder): Triple<Int, Int, String> {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(AbxBridgeContract.DESCRIPTOR)
            binder.transact(AbxBridgeContract.TRANSACTION_PING, data, reply, 0)
            reply.readException()
            val uid = reply.readInt()
            val pid = reply.readInt()
            val ver = reply.readString().orEmpty()
            return Triple(uid, pid, ver)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun callGetInfo(binder: IBinder): String {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(AbxBridgeContract.DESCRIPTOR)
            binder.transact(AbxBridgeContract.TRANSACTION_GET_INFO, data, reply, 0)
            reply.readException()
            reply.readInt() // uid
            reply.readInt() // pid
            return reply.readString().orEmpty()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
