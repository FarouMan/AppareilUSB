package com.example.abx.root

import com.example.abx.core.PrivilegeTier
import com.example.abx.core.RootSolution
import com.example.abx.core.RootStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

data class ShellExecutionResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val usedRoot: Boolean,
    val timedOut: Boolean = false
) {
    val isSuccess: Boolean get() = exitCode == 0 && !timedOut
}

class RootEngine {

    private val suBinaryCandidates = listOf(
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/vendor/bin/su"
    )

    @Volatile
    var lastStatus: RootStatus = RootStatus()
        private set

    suspend fun probeRootStatus(): RootStatus = withContext(Dispatchers.IO) {
        val candidatePath = suBinaryCandidates.firstOrNull { File(it).exists() }
        val idResult = executeSu("id", timeoutMs = 4500L)
        val granted = idResult.isSuccess && idResult.stdout.contains("uid=0")

        val selinux = runCatching {
            val res = executeShell(if (granted) "getenforce" else "cat /sys/fs/selinux/enforce", preferRoot = granted)
            when {
                res.stdout.contains("Enforcing", ignoreCase = true) || res.stdout.trim() == "1" -> "Enforcing"
                res.stdout.contains("Permissive", ignoreCase = true) || res.stdout.trim() == "0" -> "Permissive"
                res.stdout.isNotBlank() -> res.stdout.trim()
                else -> "Protégé / Non lisible"
            }
        }.getOrDefault("Inconnu")

        if (!granted) {
            val status = RootStatus(
                isChecked = true,
                isGranted = false,
                solution = detectUnprivilegedHint(),
                suPath = candidatePath,
                versionInfo = "",
                selinuxMode = selinux,
                modules = emptyList(),
                diagnosticMessage = if (candidatePath != null) {
                    "Binaire détecté ($candidatePath), accès su refusé ou non accordé. Les modes USB Host ADB et Wireless restent pleinement actifs."
                } else {
                    "Aucun gestionnaire root actif (appareil non rooté). Les modes USB Host ADB et Wireless fonctionnent sans root."
                }
            )
            lastStatus = status
            return@withContext status
        }

        val probeScript = """
            echo "__MAGISK__=$(magisk -V 2>/dev/null || magisk -v 2>/dev/null)"
            echo "__KSU_VER__=$(/data/adb/ksu/bin/ksud -V 2>/dev/null || ksud -V 2>/dev/null)"
            echo "__KSU_DIR__=$([ -d /data/adb/ksu ] && echo 1 || echo 0)"
            echo "__APATCH_VER__=$(/data/adb/ap/bin/apd -V 2>/dev/null || apd -V 2>/dev/null)"
            echo "__APATCH_DIR__=$([ -d /data/adb/ap ] && echo 1 || echo 0)"
            echo "__MAGISK_DIR__=$([ -d /data/adb/magisk ] && echo 1 || echo 0)"
            echo "__WHICH_SU__=$(which su 2>/dev/null)"
            echo "__MODS__=$(ls -1 /data/adb/modules 2>/dev/null | tr '\n' '|')"
        """.trimIndent()

        val probeOut = executeSu(probeScript, timeoutMs = 4500L).stdout
        val kv = parseMarkerOutput(probeOut)

        val magiskVer = kv["__MAGISK__"].orEmpty()
        val ksuVer = kv["__KSU_VER__"].orEmpty()
        val apatchVer = kv["__APATCH_VER__"].orEmpty()
        val hasKsu = kv["__KSU_DIR__"] == "1" || ksuVer.isNotEmpty()
        val hasApatch = kv["__APATCH_DIR__"] == "1" || apatchVer.isNotEmpty()
        val hasMagisk = kv["__MAGISK_DIR__"] == "1" || magiskVer.isNotEmpty()

        val (solution, versionLabel) = when {
            hasApatch -> RootSolution.APATCH to apatchVer.ifEmpty { "APatch détecté (/data/adb/ap)" }
            hasKsu && ksuVer.contains("next", ignoreCase = true) ->
                RootSolution.KERNELSU_NEXT to ksuVer
            hasKsu -> RootSolution.KERNELSU to ksuVer.ifEmpty { "KernelSU détecté (/data/adb/ksu)" }
            hasMagisk -> RootSolution.MAGISK to magiskVer.ifEmpty { "Magisk détecté" }
            else -> RootSolution.GENERIC_SU to (kv["__WHICH_SU__"].orEmpty().ifEmpty { "su UID 0" })
        }

        val modules = kv["__MODS__"].orEmpty()
            .split('|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val finalSuPath = kv["__WHICH_SU__"]?.takeIf { it.isNotBlank() } ?: candidatePath

        val status = RootStatus(
            isChecked = true,
            isGranted = true,
            solution = solution,
            suPath = finalSuPath,
            versionInfo = versionLabel,
            selinuxMode = selinux,
            modules = modules,
            diagnosticMessage = "${solution.displayName} actif (UID 0) • SELinux : $selinux"
        )
        lastStatus = status
        status
    }

    suspend fun executeShell(
        command: String,
        preferRoot: Boolean,
        timeoutMs: Long = 8000L
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        if (preferRoot) {
            val res = executeSu(command, timeoutMs)
            if (res.isSuccess || lastStatus.isGranted) return@withContext res
        }
        executeInternal("sh", command, usedRoot = false, timeoutMs = timeoutMs)
    }

    suspend fun executeSu(command: String, timeoutMs: Long = 8000L): ShellExecutionResult =
        withContext(Dispatchers.IO) {
            executeInternal("su", command, usedRoot = true, timeoutMs = timeoutMs)
        }

    fun currentLocalTier(): PrivilegeTier =
        if (lastStatus.isGranted) PrivilegeTier.ROOT_UID0 else PrivilegeTier.APP_USER

    private fun detectUnprivilegedHint(): RootSolution = when {
        File("/data/adb/ap").exists() -> RootSolution.APATCH
        File("/data/adb/ksu").exists() -> RootSolution.KERNELSU
        File("/data/adb/magisk").exists() || File("/sbin/.magisk").exists() -> RootSolution.MAGISK
        else -> RootSolution.NONE
    }

    private fun parseMarkerOutput(output: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        output.lineSequence().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        return map
    }

    private suspend fun executeInternal(
        shellBin: String,
        command: String,
        usedRoot: Boolean,
        timeoutMs: Long
    ): ShellExecutionResult {
        return try {
            val res = withTimeoutOrNull(timeoutMs) {
                val process = ProcessBuilder(shellBin, "-c", command).start()
                val stdout = process.inputStream.bufferedReader().use { it.readText() }
                val stderr = process.errorStream.bufferedReader().use { it.readText() }
                val code = process.waitFor()
                ShellExecutionResult(
                    exitCode = code,
                    stdout = stdout.trimEnd(),
                    stderr = stderr.trimEnd(),
                    usedRoot = usedRoot
                )
            }
            res ?: ShellExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "Timeout (${timeoutMs}ms) dépassé.",
                usedRoot = usedRoot,
                timedOut = true
            )
        } catch (e: Exception) {
            ShellExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = e.message ?: "Impossible d'exécuter $shellBin",
                usedRoot = usedRoot
            )
        }
    }
}
