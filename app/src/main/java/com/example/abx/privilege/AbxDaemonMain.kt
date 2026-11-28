package com.example.abx.privilege

import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import java.io.File
import java.util.concurrent.CountDownLatch

object AbxBridgeContract {
    const val DESCRIPTOR = "com.example.abx.privilege.IAbxBridge"
    const val TRANSACTION_PING = IBinder.FIRST_CALL_TRANSACTION + 0
    const val TRANSACTION_GET_INFO = IBinder.FIRST_CALL_TRANSACTION + 1
    const val TRANSACTION_EXEC_SHELL = IBinder.FIRST_CALL_TRANSACTION + 2
    const val TRANSACTION_CHECK_CAPABILITY = IBinder.FIRST_CALL_TRANSACTION + 3
    const val TRANSACTION_STOP = IBinder.FIRST_CALL_TRANSACTION + 4
}

class AbxBinderService(
    private val shutdownLatch: CountDownLatch
) : Binder() {

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        return when (code) {
            AbxBridgeContract.TRANSACTION_PING -> {
                data.enforceInterface(AbxBridgeContract.DESCRIPTOR)
                reply?.writeNoException()
                reply?.writeInt(Process.myUid())
                reply?.writeInt(Process.myPid())
                reply?.writeString("ABX-Binder-1.0")
                true
            }
            AbxBridgeContract.TRANSACTION_GET_INFO -> {
                data.enforceInterface(AbxBridgeContract.DESCRIPTOR)
                val selinux = runCatching {
                    File("/sys/fs/selinux/enforce").readText().trim()
                }.getOrDefault("unknown")
                reply?.writeNoException()
                reply?.writeInt(Process.myUid())
                reply?.writeInt(Process.myPid())
                reply?.writeString(selinux)
                true
            }
            AbxBridgeContract.TRANSACTION_EXEC_SHELL -> {
                data.enforceInterface(AbxBridgeContract.DESCRIPTOR)
                val command = data.readString().orEmpty()
                val res = executePrivilegedCommand(command)
                reply?.writeNoException()
                reply?.writeInt(res.first)
                reply?.writeString(res.second)
                reply?.writeString(res.third)
                true
            }
            AbxBridgeContract.TRANSACTION_CHECK_CAPABILITY -> {
                data.enforceInterface(AbxBridgeContract.DESCRIPTOR)
                val cap = data.readString().orEmpty()
                val uid = Process.myUid()
                val supported = when (cap) {
                    "pm_grant_revoke", "dumpsys", "am_force_stop", "appops", "shell_exec" ->
                        uid == 0 || uid == 2000
                    "kernel_sysctl", "selinux_policy", "mount_rw" ->
                        uid == 0
                    else -> false
                }
                reply?.writeNoException()
                reply?.writeInt(if (supported) 1 else 0)
                reply?.writeString(
                    if (supported) "Disponible sous UID $uid"
                    else "Requiert UID 0 (Root) — démon actuel UID $uid"
                )
                true
            }
            AbxBridgeContract.TRANSACTION_STOP -> {
                data.enforceInterface(AbxBridgeContract.DESCRIPTOR)
                reply?.writeNoException()
                shutdownLatch.countDown()
                true
            }
            else -> super.onTransact(code, data, reply, flags)
        }
    }

    private fun executePrivilegedCommand(command: String): Triple<Int, String, String> {
        return try {
            val pb = ProcessBuilder("/system/bin/sh", "-c", command)
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            val err = proc.errorStream.bufferedReader().use { it.readText() }
            val code = proc.waitFor()
            Triple(code, out.trimEnd(), err.trimEnd())
        } catch (e: Exception) {
            Triple(-1, "", e.message ?: "Erreur exécution daemon")
        }
    }
}

/**
 * Point d'entrée natif lancé par `/system/bin/app_process /system/bin com.example.abx.privilege.AbxDaemonMain <authority>`.
 */
object AbxDaemonMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val authority = args.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: "com.aistudio.kernpulse.rx419m.abx.privilege"

        @Suppress("DEPRECATION")
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper()
        }

        val latch = CountDownLatch(1)
        val service = AbxBinderService(latch)

        val registered = registerWithAppProvider(authority, service)
        if (!registered) {
            System.err.println("ABX_DAEMON_ERR: impossible d'enregistrer le Binder auprès de $authority")
            return
        }

        println("ABX_DAEMON_READY uid=${Process.myUid()} pid=${Process.myPid()}")
        latch.await()
    }

    private fun registerWithAppProvider(authority: String, binder: IBinder): Boolean {
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val systemMain = atClass.getMethod("systemMain").invoke(null)
            val context = atClass.getMethod("getSystemContext").invoke(systemMain) as Context
            val uri = Uri.parse("content://$authority")
            val bundle = Bundle().apply {
                putBinder(AbxPrivilegeProvider.KEY_BINDER, binder)
            }
            val result = context.contentResolver.call(
                uri,
                AbxPrivilegeProvider.METHOD_REGISTER_DAEMON,
                null,
                bundle
            )
            result?.getBoolean(AbxPrivilegeProvider.KEY_OK, false) == true
        }.getOrElse { err ->
            System.err.println("ABX_DAEMON_REGISTER_ERR: ${err.message}")
            false
        }
    }
}
