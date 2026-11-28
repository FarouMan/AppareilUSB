package com.example.abx.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.abx.core.SavedWirelessHost
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.abxDataStore: DataStore<Preferences> by preferencesDataStore(name = "abx_preferences")

enum class AbxThemeMode {
    DARK,
    LIGHT,
    SYSTEM
}

data class AbxUserPreferences(
    val themeMode: AbxThemeMode = AbxThemeMode.DARK,
    val dynamicColorEnabled: Boolean = false,
    val hostBannerName: String = "abx@android-bridge-x",
    val savedWirelessHosts: List<SavedWirelessHost> = emptyList(),
    val authorizedClientPackages: Set<String> = emptySet()
)

class AbxPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("abx_theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("abx_dynamic_color")
        val HOST_BANNER = stringPreferencesKey("abx_host_banner")
        val WIRELESS_HOSTS_JSON = stringPreferencesKey("abx_wireless_hosts_json")
        val AUTHORIZED_PACKAGES = stringSetPreferencesKey("abx_authorized_packages")
    }

    val preferencesFlow: Flow<AbxUserPreferences> = context.abxDataStore.data.map { prefs ->
        val theme = runCatching {
            AbxThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: AbxThemeMode.DARK.name)
        }.getOrDefault(AbxThemeMode.DARK)

        val hosts = parseHosts(prefs[Keys.WIRELESS_HOSTS_JSON].orEmpty())
        AbxUserPreferences(
            themeMode = theme,
            dynamicColorEnabled = prefs[Keys.DYNAMIC_COLOR] ?: false,
            hostBannerName = prefs[Keys.HOST_BANNER] ?: "abx@android-bridge-x",
            savedWirelessHosts = hosts,
            authorizedClientPackages = prefs[Keys.AUTHORIZED_PACKAGES] ?: emptySet()
        )
    }

    suspend fun setThemeMode(mode: AbxThemeMode) {
        context.abxDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.abxDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun saveWirelessHost(host: SavedWirelessHost) {
        context.abxDataStore.edit { prefs ->
            val current = parseHosts(prefs[Keys.WIRELESS_HOSTS_JSON].orEmpty())
                .filterNot { it.host == host.host && it.port == host.port }
            val updated = (listOf(host) + current).take(12)
            prefs[Keys.WIRELESS_HOSTS_JSON] = encodeHosts(updated)
        }
    }

    suspend fun removeWirelessHost(host: String, port: Int) {
        context.abxDataStore.edit { prefs ->
            val updated = parseHosts(prefs[Keys.WIRELESS_HOSTS_JSON].orEmpty())
                .filterNot { it.host == host && it.port == port }
            prefs[Keys.WIRELESS_HOSTS_JSON] = encodeHosts(updated)
        }
    }

    suspend fun setPackageAuthorized(packageName: String, authorized: Boolean) {
        context.abxDataStore.edit { prefs ->
            val current = (prefs[Keys.AUTHORIZED_PACKAGES] ?: emptySet()).toMutableSet()
            if (authorized) current.add(packageName) else current.remove(packageName)
            prefs[Keys.AUTHORIZED_PACKAGES] = current
        }
    }

    private fun parseHosts(raw: String): List<SavedWirelessHost> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                SavedWirelessHost(
                    label = obj.optString("label", obj.optString("host")),
                    host = obj.optString("host"),
                    port = obj.optInt("port", 5555),
                    useTls = obj.optBoolean("tls", true),
                    lastConnectedMs = obj.optLong("ts", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeHosts(hosts: List<SavedWirelessHost>): String {
        val arr = JSONArray()
        hosts.forEach { h ->
            arr.put(
                JSONObject().apply {
                    put("label", h.label)
                    put("host", h.host)
                    put("port", h.port)
                    put("tls", h.useTls)
                    put("ts", h.lastConnectedMs)
                }
            )
        }
        return arr.toString()
    }
}
