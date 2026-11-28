package com.example.abx.adb

import com.example.abx.core.RemoteFileEntry
import com.example.abx.security.AdbKeyManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class AdbStream(
    val localId: Int,
    internal val remoteId: Int,
    private val session: AdbSession
) {
    internal val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    internal val writeAck = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    var isClosed: Boolean = false
        internal set

    suspend fun readChunk(): ByteArray? = incoming.receiveCatching().getOrNull()

    suspend fun write(data: ByteArray) {
        if (isClosed) throw IOException("Flux ADB #$localId fermé.")
        val maxChunk = session.maxDataPerPacket.coerceAtMost(64 * 1024)
        var offset = 0
        while (offset < data.size) {
            if (isClosed) throw IOException("Flux ADB #$localId fermé pendant l'écriture.")
            val len = minOf(maxChunk, data.size - offset)
            val slice = if (offset == 0 && len == data.size) data else data.copyOfRange(offset, offset + len)
            session.sendPacket(AdbPacket(AdbCommands.WRTE, localId, remoteId, slice))
            withTimeout(15_000L) {
                writeAck.receive()
            }
            offset += len
        }
    }

    suspend fun writeString(text: String) {
        write(text.toByteArray(Charsets.UTF_8))
    }

    suspend fun readAllText(): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val chunk = readChunk() ?: break
            out.write(chunk)
        }
        return out.toString("UTF-8")
    }

    suspend fun close() {
        if (!isClosed) {
            isClosed = true
            runCatching { session.sendPacket(AdbPacket(AdbCommands.CLSE, localId, remoteId)) }
            incoming.close()
            writeAck.close()
        }
    }
}

class AdbSession(
    private val transport: AdbTransport,
    private val keyManager: AdbKeyManager,
    private val hostName: String = "abx@android-bridge-x"
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nextLocalId = AtomicInteger(1)
    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private val pendingOpens = ConcurrentHashMap<Int, CompletableDeferred<Int>>()
    private var readerJob: Job? = null

    @Volatile
    var deviceBanner: String = ""
        private set

    @Volatile
    var maxDataPerPacket: Int = AdbCommands.DEFAULT_MAX_DATA
        private set

    @Volatile
    var isConnected: Boolean = false
        private set

    var onAwaitingTargetConfirmation: (() -> Unit)? = null
    var onDisconnected: ((String?) -> Unit)? = null

    suspend fun connect(authTimeoutMs: Long = 60_000L) = withContext(Dispatchers.IO) {
        val banner = "host::features=shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,abb_exec,sendrecv_v2\u0000"
        transport.writePacket(
            AdbPacket(
                command = AdbCommands.CNXN,
                arg0 = AdbCommands.VERSION_NO_CHECKSUM,
                arg1 = transport.maxPayloadSize,
                payload = banner.toByteArray(Charsets.UTF_8)
            )
        )

        var sentSignature = false
        var sentPubKey = false
        val deadline = System.currentTimeMillis() + authTimeoutMs

        while (true) {
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1000L)
            val pkt = transport.readPacket(timeoutMs = remaining.toInt().coerceAtMost(20_000))
            when (pkt.command) {
                AdbCommands.CNXN -> {
                    maxDataPerPacket = pkt.arg1.coerceIn(4096, AdbCommands.DEFAULT_MAX_DATA)
                    deviceBanner = pkt.payload.toString(Charsets.UTF_8).trimEnd('\u0000')
                    isConnected = true
                    startReaderLoop()
                    return@withContext
                }
                AdbCommands.AUTH -> {
                    if (pkt.arg0 == AdbCommands.AUTH_TOKEN) {
                        if (!sentSignature) {
                            sentSignature = true
                            val sig = keyManager.signAdbToken(pkt.payload)
                            transport.writePacket(
                                AdbPacket(AdbCommands.AUTH, AdbCommands.AUTH_SIGNATURE, 0, sig)
                            )
                        } else if (!sentPubKey) {
                            sentPubKey = true
                            onAwaitingTargetConfirmation?.invoke()
                            val pubBytes = keyManager.getEncodedAdbPublicKeyBytes(hostName)
                            transport.writePacket(
                                AdbPacket(AdbCommands.AUTH, AdbCommands.AUTH_RSAPUBLICKEY, 0, pubBytes)
                            )
                        } else {
                            throw IOException("Authentification RSA refusée par la cible.")
                        }
                    }
                }
                else -> {
                    throw IOException("Paquet inattendu pendant handshake : ${AdbCommands.nameOf(pkt.command)}")
                }
            }
        }
    }

    private fun startReaderLoop() {
        readerJob = scope.launch {
            var disconnectReason: String? = null
            try {
                while (isConnected && transport.isOpen) {
                    val pkt = transport.readPacket(timeoutMs = 0)
                    when (pkt.command) {
                        AdbCommands.OKAY -> {
                            val localId = pkt.arg1
                            val remoteId = pkt.arg0
                            val pending = pendingOpens.remove(localId)
                            if (pending != null) {
                                pending.complete(remoteId)
                            } else {
                                streams[localId]?.writeAck?.trySend(Unit)
                            }
                        }
                        AdbCommands.WRTE -> {
                            val localId = pkt.arg1
                            val remoteId = pkt.arg0
                            val stream = streams[localId]
                            if (stream != null && !stream.isClosed) {
                                stream.incoming.trySend(pkt.payload)
                                sendPacket(AdbPacket(AdbCommands.OKAY, localId, remoteId))
                            }
                        }
                        AdbCommands.CLSE -> {
                            val localId = pkt.arg1
                            pendingOpens.remove(localId)?.completeExceptionally(
                                IOException("Canal refusé par la cible (CLSE).")
                            )
                            streams.remove(localId)?.let { st ->
                                st.isClosed = true
                                st.incoming.close()
                                st.writeAck.close()
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                disconnectReason = e.message ?: "Session interrompue"
            } finally {
                isConnected = false
                pendingOpens.values.forEach {
                    it.completeExceptionally(IOException(disconnectReason ?: "Session ADB fermée"))
                }
                pendingOpens.clear()
                streams.values.forEach { st ->
                    st.isClosed = true
                    st.incoming.close()
                    st.writeAck.close()
                }
                streams.clear()
                onDisconnected?.invoke(disconnectReason)
            }
        }
    }

    internal suspend fun sendPacket(packet: AdbPacket) {
        if (!isConnected) throw IOException("Session ADB non connectée.")
        transport.writePacket(packet)
    }

    suspend fun openStream(destination: String): AdbStream {
        if (!isConnected) throw IOException("Session ADB non connectée.")
        val localId = nextLocalId.getAndIncrement()
        val deferred = CompletableDeferred<Int>()
        pendingOpens[localId] = deferred

        val payload = "$destination\u0000".toByteArray(Charsets.UTF_8)
        sendPacket(AdbPacket(AdbCommands.OPEN, localId, 0, payload))

        val remoteId = withTimeout(10_000L) { deferred.await() }
        val stream = AdbStream(localId, remoteId, this)
        streams[localId] = stream
        return stream
    }

    suspend fun execShellCommand(command: String): String {
        val stream = openStream("shell:$command")
        return try {
            stream.readAllText()
        } finally {
            stream.close()
        }
    }

    fun streamLogcat(args: String = "-v threadtime"): Flow<String> = flow {
        val stream = openStream("shell:logcat $args")
        val buffer = StringBuilder()
        try {
            while (true) {
                val chunk = stream.readChunk() ?: break
                buffer.append(chunk.toString(Charsets.UTF_8))
                while (true) {
                    val nl = buffer.indexOf('\n')
                    if (nl < 0) break
                    val line = buffer.substring(0, nl).trimEnd('\r')
                    buffer.delete(0, nl + 1)
                    if (line.isNotEmpty()) emit(line)
                }
            }
        } finally {
            stream.close()
        }
    }.flowOn(Dispatchers.IO)

    suspend fun getProps(): Map<String, String> {
        val raw = execShellCommand("getprop")
        val regex = Regex("""^\[([^\]]+)\]:\s*\[(.*)\]$""")
        val map = linkedMapOf<String, String>()
        for (line in raw.lineSequence()) {
            val match = regex.matchEntire(line.trim())
            if (match != null) {
                map[match.groupValues[1]] = match.groupValues[2]
            }
        }
        return map
    }

    suspend fun syncPush(
        input: InputStream,
        remotePath: String,
        totalBytes: Long,
        modeOctal: Int = 0b110_100_100, // 0644
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ) {
        val stream = openStream("sync:")
        try {
            val spec = "$remotePath,$modeOctal".toByteArray(Charsets.UTF_8)
            stream.write(syncPacketHeader("SEND", spec.size) + spec)

            val buf = ByteArray(48 * 1024)
            var sentTotal = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                val chunk = if (n == buf.size) buf else buf.copyOf(n)
                stream.write(syncPacketHeader("DATA", n) + chunk)
                sentTotal += n
                onProgress(sentTotal, totalBytes)
            }

            val mtimeSec = (System.currentTimeMillis() / 1000L).toInt()
            stream.write(syncPacketHeader("DONE", mtimeSec))

            val resp = readSyncExact(stream, 8)
            val id = String(resp, 0, 4, Charsets.US_ASCII)
            val arg = ByteBuffer.wrap(resp, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id == "FAIL") {
                val errBytes = if (arg in 1..4096) readSyncExact(stream, arg) else ByteArray(0)
                throw IOException("Sync SEND refusé : ${errBytes.toString(Charsets.UTF_8)}")
            } else if (id != "OKAY") {
                throw IOException("Réponse sync inattendue : $id")
            }
        } finally {
            stream.close()
        }
    }

    suspend fun syncPull(
        remotePath: String,
        output: OutputStream,
        onProgress: (Long) -> Unit = {}
    ) {
        val stream = openStream("sync:")
        try {
            val pathBytes = remotePath.toByteArray(Charsets.UTF_8)
            stream.write(syncPacketHeader("RECV", pathBytes.size) + pathBytes)
            var total = 0L
            val reader = SyncStreamReader(stream)
            while (true) {
                val hdr = reader.readExact(8)
                val id = String(hdr, 0, 4, Charsets.US_ASCII)
                val len = ByteBuffer.wrap(hdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                when (id) {
                    "DATA" -> {
                        if (len > 0) {
                            val data = reader.readExact(len)
                            output.write(data)
                            total += len
                            onProgress(total)
                        }
                    }
                    "DONE" -> break
                    "FAIL" -> {
                        val msg = if (len in 1..4096) reader.readExact(len).toString(Charsets.UTF_8) else "Erreur RECV"
                        throw IOException("Sync RECV échoué : $msg")
                    }
                    else -> throw IOException("Réponse sync RECV inattendue : $id")
                }
            }
            output.flush()
        } finally {
            stream.close()
        }
    }

    suspend fun syncList(remoteDir: String): List<RemoteFileEntry> {
        val stream = openStream("sync:")
        return try {
            val pathBytes = remoteDir.toByteArray(Charsets.UTF_8)
            stream.write(syncPacketHeader("LIST", pathBytes.size) + pathBytes)
            val reader = SyncStreamReader(stream)
            val entries = mutableListOf<RemoteFileEntry>()
            while (true) {
                val hdr = reader.readExact(4)
                val id = String(hdr, 0, 4, Charsets.US_ASCII)
                when (id) {
                    "DENT" -> {
                        val meta = reader.readExact(16)
                        val bb = ByteBuffer.wrap(meta).order(ByteOrder.LITTLE_ENDIAN)
                        val mode = bb.int
                        val size = bb.int.toLong() and 0xFFFFFFFFL
                        val mtime = bb.int.toLong() and 0xFFFFFFFFL
                        val nameLen = bb.int
                        val name = if (nameLen > 0) reader.readExact(nameLen).toString(Charsets.UTF_8) else ""
                        if (name != "." && name != "..") {
                            val isDir = (mode and 0x4000) != 0
                            entries.add(RemoteFileEntry(name, mode, size, mtime, isDir))
                        }
                    }
                    "DONE" -> {
                        reader.readExact(16) // 4 ints restants du DONE DENT
                        break
                    }
                    "FAIL" -> {
                        val lenBuf = reader.readExact(4)
                        val len = ByteBuffer.wrap(lenBuf).order(ByteOrder.LITTLE_ENDIAN).int
                        val msg = if (len in 1..4096) reader.readExact(len).toString(Charsets.UTF_8) else "Erreur LIST"
                        throw IOException(msg)
                    }
                    else -> break
                }
            }
            entries.sortedWith(compareByDescending<RemoteFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
        } finally {
            stream.close()
        }
    }

    suspend fun installApk(
        apkInputStream: InputStream,
        sizeBytes: Long,
        onProgress: (Long, Long) -> Unit
    ): String {
        val remoteTmp = "/data/local/tmp/abx_install_${System.currentTimeMillis()}.apk"
        syncPush(apkInputStream, remoteTmp, sizeBytes, onProgress = onProgress)
        return try {
            execShellCommand("pm install -r -d '$remoteTmp'")
        } finally {
            runCatching { execShellCommand("rm -f '$remoteTmp'") }
        }
    }

    suspend fun uninstallPackage(packageName: String): String =
        execShellCommand("pm uninstall '${packageName.replace("'", "")}'")

    suspend fun reboot(mode: String = "") {
        val dest = if (mode.isBlank()) "reboot:" else "reboot:$mode"
        runCatching {
            val st = openStream(dest)
            st.readAllText()
            st.close()
        }
    }

    fun close() {
        isConnected = false
        readerJob?.cancel()
        scope.cancel()
        transport.close()
    }

    private suspend fun readSyncExact(stream: AdbStream, n: Int): ByteArray =
        SyncStreamReader(stream).readExact(n)

    private fun syncPacketHeader(id4: String, arg: Int): ByteArray {
        val out = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        out.put(id4.toByteArray(Charsets.US_ASCII), 0, 4)
        out.putInt(arg)
        return out.array()
    }

    private class SyncStreamReader(private val stream: AdbStream) {
        private val buf = ByteArrayOutputStream()
        private var pos = 0
        private var data = ByteArray(0)

        suspend fun readExact(count: Int): ByteArray {
            val out = ByteArray(count)
            var filled = 0
            while (filled < count) {
                if (pos >= data.size) {
                    val next = stream.readChunk() ?: throw IOException("Fin inattendue du flux sync:")
                    data = next
                    pos = 0
                }
                val take = minOf(count - filled, data.size - pos)
                System.arraycopy(data, pos, out, filled, take)
                pos += take
                filled += take
            }
            return out
        }
    }
}
