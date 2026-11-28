package com.example.abx.security

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Générateur autonome de certificat X.509 v3 auto-signé (ASN.1 DER pur) pour
 * l'authentification mutuelle TLS 1.3 ADB Wireless Debugging (RSA-2048 ou EC P-256).
 */
object X509CertGenerator {

    fun generateEcP256KeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        return kpg.generateKeyPair()
    }

    fun generateSelfSignedCert(
        keyPair: KeyPair,
        commonName: String = "Android Bridge X"
    ): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 86_400_000L)
        val notAfter = Date(minOf(now + 10L * 365L * 86_400_000L, 2_524_521_600_000L))
        val serial = BigInteger(63, java.security.SecureRandom()).abs().max(BigInteger.ONE)

        val isRsa = keyPair.private.algorithm.equals("RSA", ignoreCase = true)
        val sigAlgSeq = if (isRsa) {
            // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption) + NULL
            derSequence(
                derOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
                    byteArrayOf(0x05, 0x00)
            )
        } else {
            // OID 1.2.840.10045.4.3.2 (ecdsa-with-SHA256), sans paramètres (RFC 5758)
            derSequence(derOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02)))
        }
        val jcaSigAlg = if (isRsa) "SHA256withRSA" else "SHA256withECDSA"

        val cnOid = derOid(byteArrayOf(0x55, 0x04, 0x03)) // 2.5.4.3 CN
        val cnVal = derUtf8String(commonName)
        val attrTypeAndVal = derSequence(cnOid + cnVal)
        val rdn = derSet(attrTypeAndVal)
        val nameSeq = derSequence(rdn)

        val validitySeq = derSequence(derUtcTime(notBefore) + derUtcTime(notAfter))
        val versionExplicit = derTag(0xA0.toByte(), derInteger(BigInteger.valueOf(2)))
        val spki = keyPair.public.encoded

        val tbsBytes = derSequence(
            versionExplicit +
                derInteger(serial) +
                sigAlgSeq +
                nameSeq +
                validitySeq +
                nameSeq +
                spki
        )

        val sig = Signature.getInstance(jcaSigAlg).apply {
            initSign(keyPair.private)
            update(tbsBytes)
        }.sign()

        val certBytes = derSequence(
            tbsBytes +
                sigAlgSeq +
                derBitString(sig)
        )

        val factory = CertificateFactory.getInstance("X.509")
        return factory.generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
    }

    private fun derTag(tag: Byte, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag.toInt())
        writeLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun derSequence(content: ByteArray): ByteArray = derTag(0x30, content)

    private fun derSet(content: ByteArray): ByteArray = derTag(0x31, content)

    private fun derOid(encodedOidBytes: ByteArray): ByteArray = derTag(0x06, encodedOidBytes)

    private fun derUtf8String(value: String): ByteArray =
        derTag(0x0C, value.toByteArray(Charsets.UTF_8))

    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

    private fun derBitString(bytes: ByteArray): ByteArray {
        val prefixed = ByteArray(bytes.size + 1)
        prefixed[0] = 0
        System.arraycopy(bytes, 0, prefixed, 1, bytes.size)
        return derTag(0x03, prefixed)
    }

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun writeLength(out: ByteArrayOutputStream, length: Int) {
        if (length < 128) {
            out.write(length)
        } else {
            val bytes = BigInteger.valueOf(length.toLong()).toByteArray().let {
                if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it
            }
            out.write(0x80 or bytes.size)
            out.write(bytes)
        }
    }
}
