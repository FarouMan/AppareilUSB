package com.example.abx.adb

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPair
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

interface AdbTransport {
    val isOpen: Boolean
    val maxPayloadSize: Int
    suspend fun writePacket(packet: AdbPacket)
    suspend fun readPacket(timeoutMs: Int = 0): AdbPacket
    fun close()
}

/**
 * Transport ADB réel sur USB Host Android (UsbDeviceConnection + endpoints Bulk IN/OUT + ZLP).
 */
class UsbAdbTransport(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
    override val maxPayloadSize: Int = AdbCommands.DEFAULT_MAX_DATA
) : AdbTransport {

    private val writeMutex = Mutex()
    private val readMutex = Mutex()

    @Volatile
    private var open = true

    override val isOpen: Boolean get() = open

    override suspend fun writePacket(packet: AdbPacket) {
        writeMutex.withLock {
            if (!open) throw IOException("Transport USB fermé.")
            val header = packet.headerBytes()
            writeBulkAll(header, 5000)
            if (packet.payload.isNotEmpty()) {
                writeBulkAll(packet.payload, 10000)
            }
        }
    }

    private fun writeBulkAll(data: ByteArray, timeoutMs: Int) {
        var offset = 0
        val chunkLimit = 16384
        while (offset < data.size) {
            if (!open) throw IOException("Transport USB fermé pendant l'écriture.")
            val toSend = minOf(chunkLimit, data.size - offset)
            val slice = if (offset == 0 && toSend == data.size) data else data.copyOfRange(offset, offset + toSend)
            val sent = connection.bulkTransfer(epOut, slice, slice.size, timeoutMs)
            if (sent < 0) {
                throw IOException("Échec bulkTransfer OUT (ret=$sent) — périphérique déconnecté ou VBUS coupé.")
            }
            if (sent == 0) {
                throw IOException("Transfert Bulk OUT bloqué (0 octet envoyé).")
            }
            offset += sent
        }
        val maxPkt = epOut.maxPacketSize.coerceAtLeast(64)
        if (data.isNotEmpty() && data.size % maxPkt == 0) {
            connection.bulkTransfer(epOut, ByteArray(0), 0, 1000)
        }
    }

    override suspend fun readPacket(timeoutMs: Int): AdbPacket {
        readMutex.withLock {
            if (!open) throw IOException("Transport USB fermé.")
            val header = readBulkExact(AdbPacket.HEADER_SIZE, timeoutMs)
            val parsed = AdbPacket.parseHeader(header, maxData = 1024 * 1024)
            val payload = if (parsed.dataLength > 0) {
                readBulkExact(parsed.dataLength, if (timeoutMs <= 0) 10000 else timeoutMs)
            } else {
                ByteArray(0)
            }
            return AdbPacket(parsed.command, parsed.arg0, parsed.arg1, payload)
        }
    }

    private fun readBulkExact(expectedBytes: Int, timeoutMs: Int): ByteArray {
        val result = ByteArray(expectedBytes)
        var offset = 0
        val maxPkt = epIn.maxPacketSize.coerceAtLeast(512)
        val scratch = ByteArray(maxOf(expectedBytes, maxPkt))

        while (offset < expectedBytes) {
            if (!open) throw IOException("Transport USB fermé pendant la lecture.")
            val remaining = expectedBytes - offset
            val requestLen = minOf(scratch.size, maxOf(remaining, maxPkt))
            val read = connection.bulkTransfer(epIn, scratch, requestLen, timeoutMs)
            if (read < 0) {
                throw IOException("Timeout ou déconnexion USB IN (ret=$read).")
            }
            if (read == 0) {
                continue
            }
            val copyCount = minOf(read, remaining)
            System.arraycopy(scratch, 0, result, offset, copyCount)
            offset += copyCount
        }
        return result
    }

    override fun close() {
        if (!open) return
        open = false
        runCatching { connection.releaseInterface(usbInterface) }
        runCatching { connection.close() }
    }
}

/**
 * Transport ADB TCP/IP ou TLS 1.3 (Wireless Debugging Android 11+ & TCP legacy 5555).
 */
class TcpAdbTransport private constructor(
    private val socket: Socket,
    override val maxPayloadSize: Int = AdbCommands.DEFAULT_MAX_DATA
) : AdbTransport {

    private val input = DataInputStream(socket.getInputStream())
    private val output: OutputStream = socket.getOutputStream()
    private val writeMutex = Mutex()
    private val readMutex = Mutex()

    @Volatile
    private var open = true

    override val isOpen: Boolean get() = open && !socket.isClosed

    override suspend fun writePacket(packet: AdbPacket) {
        writeMutex.withLock {
            if (!isOpen) throw IOException("Socket ADB fermée.")
            output.write(packet.toCombinedBytes())
            output.flush()
        }
    }

    override suspend fun readPacket(timeoutMs: Int): AdbPacket {
        readMutex.withLock {
            if (!isOpen) throw IOException("Socket ADB fermée.")
            if (timeoutMs > 0) {
                socket.soTimeout = timeoutMs
            }
            val header = ByteArray(AdbPacket.HEADER_SIZE)
            input.readFully(header)
            val parsed = AdbPacket.parseHeader(header, maxData = 1024 * 1024)
            val payload = ByteArray(parsed.dataLength)
            if (parsed.dataLength > 0) {
                input.readFully(payload)
            }
            return AdbPacket(parsed.command, parsed.arg0, parsed.arg1, payload)
        }
    }

    override fun close() {
        open = false
        runCatching { socket.close() }
    }

    companion object {
        fun connectPlain(host: String, port: Int, connectTimeoutMs: Int = 5000): TcpAdbTransport {
            val sock = Socket()
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(host, port), connectTimeoutMs)
            return TcpAdbTransport(sock)
        }

        fun connectTls(
            host: String,
            port: Int,
            clientKeyPair: KeyPair,
            clientCert: X509Certificate,
            connectTimeoutMs: Int = 6000
        ): TcpAdbTransport {
            val sslCtx = createAdbSslContext(clientKeyPair.private, clientCert)
            val raw = Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(host, port), connectTimeoutMs)
            }
            val ssl = sslCtx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            ssl.useClientMode = true
            ssl.startHandshake()
            return TcpAdbTransport(ssl)
        }

        fun createAdbSslContext(privateKey: PrivateKey, cert: X509Certificate): SSLContext {
            val km = object : X509ExtendedKeyManager() {
                private val alias = "abx-adb-tls"
                override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String> = arrayOf(alias)
                override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?): String = alias
                override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? = null
                override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?): String? = null
                override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(cert)
                override fun getPrivateKey(alias: String?): PrivateKey = privateKey
            }
            // Trust-On-First-Use côté client pour le certificat éphémère/auto-signé de adbd
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            return SSLContext.getInstance("TLS").apply {
                init(arrayOf<KeyManager>(km), arrayOf<TrustManager>(tm), java.security.SecureRandom())
            }
        }
    }
}
