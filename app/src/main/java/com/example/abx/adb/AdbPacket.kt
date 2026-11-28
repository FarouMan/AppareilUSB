package com.example.abx.adb

import java.nio.ByteBuffer
import java.nio.ByteOrder

object AdbCommands {
    const val SYNC = 0x434E5953 // "SYNC"
    const val CNXN = 0x4E584E43 // "CNXN"
    const val AUTH = 0x48545541 // "AUTH"
    const val OPEN = 0x4E45504F // "OPEN"
    const val OKAY = 0x59414B4F // "OKAY"
    const val CLSE = 0x45534C43 // "CLSE"
    const val WRTE = 0x45545257 // "WRTE"

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    const val VERSION_NO_CHECKSUM = 0x01000001
    const val DEFAULT_MAX_DATA = 256 * 1024

    fun nameOf(cmd: Int): String = when (cmd) {
        SYNC -> "SYNC"
        CNXN -> "CNXN"
        AUTH -> "AUTH"
        OPEN -> "OPEN"
        OKAY -> "OKAY"
        CLSE -> "CLSE"
        WRTE -> "WRTE"
        else -> "0x${cmd.toUInt().toString(16)}"
    }
}

data class AdbPacket(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val payload: ByteArray = ByteArray(0)
) {
    fun headerBytes(): ByteArray {
        val sum = computeChecksum(payload)
        return ByteBuffer.allocate(HEADER_SIZE)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(sum)
            .putInt(command xor -1)
            .array()
    }

    fun toCombinedBytes(): ByteArray {
        val header = headerBytes()
        if (payload.isEmpty()) return header
        val combined = ByteArray(header.size + payload.size)
        System.arraycopy(header, 0, combined, 0, header.size)
        System.arraycopy(payload, 0, combined, header.size, payload.size)
        return combined
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AdbPacket) return false
        return command == other.command &&
            arg0 == other.arg0 &&
            arg1 == other.arg1 &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = command
        result = 31 * result + arg0
        result = 31 * result + arg1
        result = 31 * result + payload.contentHashCode()
        return result
    }

    companion object {
        const val HEADER_SIZE = 24

        fun computeChecksum(payload: ByteArray): Int {
            var sum = 0
            for (b in payload) {
                sum += (b.toInt() and 0xFF)
            }
            return sum
        }

        fun parseHeader(header: ByteArray, maxData: Int = 1024 * 1024): ParsedHeader {
            require(header.size == HEADER_SIZE) { "Taille d'en-tête ADB invalide : ${header.size}" }
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = bb.int
            val arg0 = bb.int
            val arg1 = bb.int
            val length = bb.int
            val crc = bb.int
            val magic = bb.int
            require((cmd xor -1) == magic) {
                "Magic ADB invalide : cmd=0x${cmd.toUInt().toString(16)} magic=0x${magic.toUInt().toString(16)}"
            }
            require(length in 0..maxData) {
                "Longueur de payload ADB hors bornes : $length"
            }
            return ParsedHeader(cmd, arg0, arg1, length, crc)
        }
    }

    data class ParsedHeader(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val dataLength: Int,
        val dataChecksum: Int
    )
}
