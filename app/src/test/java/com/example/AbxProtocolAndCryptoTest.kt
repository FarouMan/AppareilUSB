package com.example

import com.example.abx.adb.AdbCommands
import com.example.abx.adb.AdbPacket
import com.example.abx.core.LogcatLevel
import com.example.abx.device.DeviceOperationsManager
import com.example.abx.security.AdbKeyManager
import com.example.abx.security.X509CertGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAKeyGenParameterSpec
import javax.crypto.Cipher

class AbxProtocolAndCryptoTest {

    @Test
    fun `adb packet header serializes and parses little endian correctly`() {
        val payload = "host::features=shell_v2\u0000".toByteArray(Charsets.UTF_8)
        val pkt = AdbPacket(
            command = AdbCommands.CNXN,
            arg0 = AdbCommands.VERSION_NO_CHECKSUM,
            arg1 = AdbCommands.DEFAULT_MAX_DATA,
            payload = payload
        )
        val hdr = pkt.headerBytes()
        assertEquals(24, hdr.size)

        val parsed = AdbPacket.parseHeader(hdr)
        assertEquals(AdbCommands.CNXN, parsed.command)
        assertEquals(AdbCommands.VERSION_NO_CHECKSUM, parsed.arg0)
        assertEquals(AdbCommands.DEFAULT_MAX_DATA, parsed.arg1)
        assertEquals(payload.size, parsed.dataLength)
        assertEquals(AdbPacket.computeChecksum(payload), parsed.dataChecksum)
    }

    @Test
    fun `mincrypt 524 byte rsa public key struct encodes valid montgomery params`() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
        val pair = kpg.generateKeyPair()
        val pub = pair.public as RSAPublicKey

        val struct = AdbKeyManager.encodeAdbPublicKeyStruct(pub)
        assertEquals(524, struct.size)

        val bb = ByteBuffer.wrap(struct).order(ByteOrder.LITTLE_ENDIAN)
        val words = bb.int
        val n0inv = bb.int.toLong() and 0xFFFFFFFFL
        val nLe = ByteArray(256).also { bb.get(it) }
        val rrLe = ByteArray(256).also { bb.get(it) }
        val exp = bb.int

        assertEquals(64, words)
        assertEquals(65537, exp)

        // Verify n * n0inv ≡ -1 (mod 2^32)
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0 = pub.modulus.mod(r32)
        val check = n0.multiply(BigInteger.valueOf(n0inv)).mod(r32)
        assertEquals(r32.subtract(BigInteger.ONE), check)

        // Verify little-endian modulus round-trip
        val nBe = nLe.reversedArray()
        assertEquals(pub.modulus, BigInteger(1, nBe))

        // Verify rr = R^2 mod n
        val expectedRr = BigInteger.ONE.shiftLeft(4096).mod(pub.modulus)
        assertEquals(expectedRr, BigInteger(1, rrLe.reversedArray()))
    }

    @Test
    fun `adb auth token signing matches raw pkcs1 sha1 digestinfo`() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
        val pair = kpg.generateKeyPair()

        val token = ByteArray(20) { (it + 1).toByte() }
        val digestInfo = AdbKeyManager.SHA1_DIGEST_INFO_PREFIX + token
        val sig = Signature.getInstance("NONEwithRSA").apply {
            initSign(pair.private)
            update(digestInfo)
        }.sign()

        assertEquals(256, sig.size)
        val decrypt = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply {
            init(Cipher.DECRYPT_MODE, pair.public)
        }.doFinal(sig)
        assertArrayEquals(digestInfo, decrypt)
    }

    @Test
    fun `self signed x509 cert verifies for both rsa and ec p256`() {
        val ecPair = X509CertGenerator.generateEcP256KeyPair()
        val ecCert = X509CertGenerator.generateSelfSignedCert(ecPair, "ABX Test EC")
        ecCert.verify(ecPair.public)

        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
        val rsaPair = kpg.generateKeyPair()
        val rsaCert = X509CertGenerator.generateSelfSignedCert(rsaPair, "ABX Test RSA")
        rsaCert.verify(rsaPair.public)
    }

    @Test
    fun `banner and logcat parsers extract device metadata and levels`() {
        val banner = "device::ro.product.name=spes;ro.product.model=Redmi Note 11;features=shell_v2,cmd,abb_exec"
        assertEquals("Redmi Note 11", DeviceOperationsManager.extractProductNameFromBanner(banner))
        val features = DeviceOperationsManager.extractFeaturesFromBanner(banner)
        assertTrue(features.contains("shell_v2"))
        assertTrue(features.contains("abb_exec"))

        val entry = DeviceOperationsManager.parseLogcatLine("11-27 21:15:01.123  1024  1045 E UsbHostManager: Interface claim failed")
        assertEquals(LogcatLevel.ERROR, entry.level)
        assertEquals("UsbHostManager", entry.tag)
        assertEquals("Interface claim failed", entry.message)
    }
}
