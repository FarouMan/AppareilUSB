package com.example.abx.privilege

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pont Binder IPC d'Android Bridge X.
 * Le démon app_process (UID 2000 shell ou UID 0 root) enregistre son IBinder ici
 * via `content call --uri content://<appId>.abx.privilege --method register_daemon`.
 */
class AbxPrivilegeProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val reply = Bundle()
        when (method) {
            METHOD_REGISTER_DAEMON -> {
                val binder = extras?.getBinder(KEY_BINDER)
                if (binder != null && binder.pingBinder()) {
                    setActiveDaemonBinder(binder)
                    reply.putBoolean(KEY_OK, true)
                } else {
                    reply.putBoolean(KEY_OK, false)
                    reply.putString(KEY_ERROR, "Binder manquant ou invalide.")
                }
            }
            METHOD_GET_BINDER -> {
                val binder = activeDaemonBinder
                if (binder != null && binder.pingBinder()) {
                    reply.putBoolean(KEY_OK, true)
                    reply.putBinder(KEY_BINDER, binder)
                    reply.putInt(KEY_CALLER_UID, Binder.getCallingUid())
                } else {
                    reply.putBoolean(KEY_OK, false)
                    reply.putString(KEY_ERROR, "Démon ABX non démarré.")
                }
            }
            else -> {
                reply.putBoolean(KEY_OK, false)
                reply.putString(KEY_ERROR, "Méthode inconnue: $method")
            }
        }
        return reply
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val METHOD_REGISTER_DAEMON = "register_daemon"
        const val METHOD_GET_BINDER = "get_binder"
        const val KEY_BINDER = "abx_binder"
        const val KEY_OK = "ok"
        const val KEY_ERROR = "error"
        const val KEY_CALLER_UID = "caller_uid"

        @Volatile
        private var activeDaemonBinder: IBinder? = null

        private val _daemonConnected = MutableStateFlow(false)
        val daemonConnected: StateFlow<Boolean> = _daemonConnected.asStateFlow()

        fun getBinder(): IBinder? {
            val b = activeDaemonBinder
            return if (b != null && b.pingBinder()) b else {
                activeDaemonBinder = null
                _daemonConnected.value = false
                null
            }
        }

        fun setActiveDaemonBinder(binder: IBinder?) {
            activeDaemonBinder = binder
            _daemonConnected.value = binder != null && binder.pingBinder()
            binder?.let {
                runCatching {
                    it.linkToDeath({
                        activeDaemonBinder = null
                        _daemonConnected.value = false
                    }, 0)
                }
            }
        }
    }
}
