package com.example.abx.wireless

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.abx.core.WirelessServiceInfo
import com.example.abx.security.AdbKeyManager
import com.example.abx.security.X509CertGenerator
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.conscrypt.Conscrypt
import java.security.PrivateKey
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.X509Certificate

class WirelessAdbManager(
    private val context: Context,
    private val keyManager: AdbKeyManager
) {
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var multicastLock: WifiManager.MulticastLock? = null
    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null

    private val _discoveredServices = MutableStateFlow<List<WirelessServiceInfo>>(emptyList())
    val discoveredServices: StateFlow<List<WirelessServiceInfo>> = _discoveredServices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _scanStatus = MutableStateFlow("Découverte mDNS inactive")
    val scanStatus: StateFlow<String> = _scanStatus.asStateFlow()

    @Volatile
    private var cachedTlsCert: X509Certificate? = null

    init {
        ensureConscryptProvider()
    }

    fun getOrCreateTlsCertificate(): X509Certificate {
        cachedTlsCert?.let { return it }
        val pair = keyManager.getOrCreateKeyPair()
        val cert = X509CertGenerator.generateSelfSignedCert(pair, "Android Bridge X")
        cachedTlsCert = cert
        return cert
    }

    fun startDiscovery() {
        val manager = nsdManager
        if (manager == null) {
            _scanStatus.value = "NsdManager indisponible sur cet appareil."
            return
        }
        if (_isScanning.value) return

        runCatching {
            val lock = wifiManager?.createMulticastLock("abx_mdns_lock")
            lock?.setReferenceCounted(false)
            lock?.acquire()
            multicastLock = lock
        }

        _discoveredServices.value = emptyList()
        _isScanning.value = true
        _scanStatus.value = "Écoute mDNS (_adb-tls-pairing & _adb-tls-connect)…"

        val pairingListener = createDiscoveryListener(SERVICE_TYPE_PAIRING, isPairing = true)
        val connectListener = createDiscoveryListener(SERVICE_TYPE_CONNECT, isPairing = false)
        pairingDiscoveryListener = pairingListener
        connectDiscoveryListener = connectListener

        runCatching {
            manager.discoverServices(SERVICE_TYPE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingListener)
        }.onFailure {
            _scanStatus.value = "Erreur découverte pairing mDNS : ${it.message}"
        }
        runCatching {
            manager.discoverServices(SERVICE_TYPE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectListener)
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager
        pairingDiscoveryListener?.let { listener ->
            runCatching { manager?.stopServiceDiscovery(listener) }
        }
        connectDiscoveryListener?.let { listener ->
            runCatching { manager?.stopServiceDiscovery(listener) }
        }
        pairingDiscoveryListener = null
        connectDiscoveryListener = null
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
        _isScanning.value = false
        _scanStatus.value = "Découverte mDNS arrêtée"
    }

    suspend fun pairWithCode(
        host: String,
        port: Int,
        pairingCode: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(host.isNotBlank()) { "Adresse IP hôte requise." }
            require(port in 1..65535) { "Port de pairing invalide ($port)." }
            require(pairingCode.length == 6 && pairingCode.all { it.isDigit() }) {
                "Le code de pairing Wireless Debugging doit comporter 6 chiffres."
            }
            val keyPair = keyManager.getOrCreateKeyPair()
            val cert = getOrCreateTlsCertificate()
            val connMgr = object : AbsAdbConnectionManager() {
                init {
                    setApi(Build.VERSION.SDK_INT)
                }

                override fun getPrivateKey(): PrivateKey = keyPair.private
                override fun getCertificate(): Certificate = cert
                override fun getDeviceName(): String = "Android Bridge X"
            }
            val ok = connMgr.pair(host.trim(), port, pairingCode.trim())
            if (!ok) {
                error("Le démon adbd a refusé le pairing SPAKE2+ (vérifiez le code et le port éphémère).")
            }
        }
    }

    private fun createDiscoveryListener(
        serviceType: String,
        isPairing: Boolean
    ): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String) {
            _isScanning.value = true
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            resolveService(serviceInfo, serviceType, isPairing)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            _discoveredServices.value = _discoveredServices.value.filterNot {
                it.serviceName == serviceInfo.serviceName && it.isPairingService == isPairing
            }
        }

        override fun onDiscoveryStopped(serviceTypeStopped: String) {
            // Géré dans stopDiscovery()
        }

        override fun onStartDiscoveryFailed(serviceTypeFailed: String, errorCode: Int) {
            _scanStatus.value = "Échec démarrage mDNS ($serviceTypeFailed, code=$errorCode)"
            _isScanning.value = false
        }

        override fun onStopDiscoveryFailed(serviceTypeFailed: String, errorCode: Int) = Unit
    }

    @Suppress("DEPRECATION")
    private fun resolveService(
        serviceInfo: NsdServiceInfo,
        serviceType: String,
        isPairing: Boolean
    ) {
        val manager = nsdManager ?: return
        manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit

            override fun onServiceResolved(resolved: NsdServiceInfo) {
                val hostAddr = resolved.host?.hostAddress ?: return
                val port = resolved.port
                if (port <= 0) return
                val entry = WirelessServiceInfo(
                    serviceName = resolved.serviceName,
                    serviceType = serviceType,
                    host = hostAddr,
                    port = port,
                    isPairingService = isPairing
                )
                val current = _discoveredServices.value.filterNot {
                    it.host == entry.host && it.port == entry.port && it.isPairingService == entry.isPairingService
                }
                _discoveredServices.value = (listOf(entry) + current)
                _scanStatus.value = "${_discoveredServices.value.size} service(s) ADB Wi-Fi détecté(s)"
            }
        })
    }

    companion object {
        const val SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp."
        const val SERVICE_TYPE_CONNECT = "_adb-tls-connect._tcp."

        private var conscryptInstalled = false

        @Synchronized
        fun ensureConscryptProvider() {
            if (!conscryptInstalled) {
                runCatching {
                    if (Security.getProvider("Conscrypt") == null) {
                        Security.insertProviderAt(Conscrypt.newProvider(), 1)
                    }
                    conscryptInstalled = true
                }
            }
        }
    }
}
