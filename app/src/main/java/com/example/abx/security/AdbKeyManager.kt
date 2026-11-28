package com.example.abx.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AdbRsaKeySummary(
    val fingerprintSha256: String,
    val publicKeyBase64: String,
    val storageMode: String,
    val keyBits: Int = 2048
)

class AdbKeyManager(private val context: Context) {
    private val keyFile = File(context.filesDir, "abx_adb_rsa_v1.enc")
    private val rawFallbackFile = File(context.filesDir, "abx_adb_rsa_v1.pkcs8")
    private val pubFile = File(context.filesDir, "abx_adb_rsa_v1.pub")

    @Volatile
    private var cachedKeyPair: KeyPair? = null

    @Volatile
    private var lastStorageMode: String = "AndroidKeyStore AES-256-GCM"

    @Synchronized
    fun getOrCreateKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }
        loadPersistedKeyPair()?.let {
            cachedKeyPair = it
            return it
        }
        return regenerateKeyPair()
    }

    @Synchronized
    fun regenerateKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
        val pair = generator.generateKeyPair()
        persistKeyPair(pair)
        cachedKeyPair = pair
        return pair
    }

    fun getSummary(hostLabel: String = "abx@android-bridge-x"): AdbRsaKeySummary {
        val pair = getOrCreateKeyPair()
        val adbPub = encodeAdbPublicKey(pair.public as RSAPublicKey, hostLabel)
        val rawStruct = encodeAdbPublicKeyStruct(pair.public as RSAPublicKey)
        val digest = MessageDigest.getInstance("SHA-256").digest(rawStruct)
        val fingerprint = digest.joinToString(":") { "%02X".format(it) }
        return AdbRsaKeySummary(
            fingerprintSha256 = fingerprint,
            publicKeyBase64 = adbPub,
            storageMode = lastStorageMode,
            keyBits = 2048
        )
    }

    /**
     * ADB AUTH_SIGNATURE signe le token de 20 octets comme un digest SHA-1 déjà calculé
     * (préfixe ASN.1 DigestInfo SHA-1 + 20 octets bruts, signé en PKCS#1 v1.5 via NONEwithRSA).
     */
    fun signAdbToken(token: ByteArray): ByteArray {
        require(token.size == 20) { "Le token ADB AUTH doit faire exactement 20 octets (reçu ${token.size})." }
        val pair = getOrCreateKeyPair()
        val digestInfo = SHA1_DIGEST_INFO_PREFIX + token
        val signature = Signature.getInstance("NONEwithRSA")
        signature.initSign(pair.private)
        signature.update(digestInfo)
        return signature.sign()
    }

    fun getEncodedAdbPublicKeyBytes(hostLabel: String = "abx@android-bridge-x"): ByteArray {
        val pair = getOrCreateKeyPair()
        val text = encodeAdbPublicKey(pair.public as RSAPublicKey, hostLabel) + "\u0000"
        return text.toByteArray(Charsets.UTF_8)
    }

    private fun persistKeyPair(pair: KeyPair) {
        val pkcs8 = pair.private.encoded
        val pubDer = pair.public.encoded
        pubFile.writeBytes(pubDer)

        val wrappedOk = runCatching {
            val masterKey = getOrCreateMasterAesKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, masterKey)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(pkcs8)
            val out = ByteBuffer.allocate(4 + iv.size + encrypted.size)
                .order(ByteOrder.BIG_ENDIAN)
                .putInt(iv.size)
                .put(iv)
                .put(encrypted)
                .array()
            keyFile.writeBytes(out)
            if (rawFallbackFile.exists()) rawFallbackFile.delete()
            lastStorageMode = "AndroidKeyStore AES-256-GCM"
        }.isSuccess

        if (!wrappedOk) {
            rawFallbackFile.writeBytes(pkcs8)
            lastStorageMode = "Stockage privé chiffré OS (filesDir 0600)"
        }
    }

    private fun loadPersistedKeyPair(): KeyPair? {
        if (keyFile.exists() && pubFile.exists()) {
            val loaded = runCatching {
                val bytes = keyFile.readBytes()
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
                val ivLen = bb.int
                val iv = ByteArray(ivLen)
                bb.get(iv)
                val encrypted = ByteArray(bb.remaining())
                bb.get(encrypted)

                val masterKey = getOrCreateMasterAesKey()
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(128, iv))
                val pkcs8 = cipher.doFinal(encrypted)
                lastStorageMode = "AndroidKeyStore AES-256-GCM"
                reconstructRsaKeyPair(pkcs8)
            }.getOrNull()
            if (loaded != null) return loaded
        }

        if (rawFallbackFile.exists()) {
            return runCatching {
                lastStorageMode = "Stockage privé OS (filesDir)"
                reconstructRsaKeyPair(rawFallbackFile.readBytes())
            }.getOrNull()
        }
        return null
    }

    private fun reconstructRsaKeyPair(pkcs8: ByteArray): KeyPair {
        val kf = KeyFactory.getInstance("RSA")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(pkcs8)) as RSAPrivateCrtKey
        val pub = kf.generatePublic(RSAPublicKeySpec(priv.modulus, priv.publicExponent))
        return KeyPair(pub, priv)
    }

    private fun getOrCreateMasterAesKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    setUnlockedDeviceRequired(false)
                }
            }
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    companion object {
        private const val KEYSTORE_ALIAS = "abx_adb_rsa_wrap_v1"
        private const val KEY_LENGTH_WORDS = 64 // 2048 bits / 32
        private const val KEY_LENGTH_BYTES = 256

        // ASN.1 DER DigestInfo prefix pour SHA-1 (OID 1.3.14.3.2.26, 20 octets)
        val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
            0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
        )

        fun encodeAdbPublicKey(publicKey: RSAPublicKey, hostLabel: String): String {
            val raw = encodeAdbPublicKeyStruct(publicKey)
            val b64 = Base64.encodeToString(raw, Base64.NO_WRAP)
            return "$b64 $hostLabel"
        }

        /**
         * Encode la structure binaire 524 octets de libmincrypt RSAPublicKey :
         * len (4B LE = 64) + n0inv (4B LE) + n (256B LE) + rr (256B LE) + exponent (4B LE)
         */
        fun encodeAdbPublicKeyStruct(publicKey: RSAPublicKey): ByteArray {
            val n = publicKey.modulus
            val e = publicKey.publicExponent.toInt()
            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0 = n.mod(r32)
            val n0Inv = r32.subtract(n0.modInverse(r32)).mod(r32).toInt()
            val rr = BigInteger.ONE.shiftLeft(KEY_LENGTH_BYTES * 8 * 2).mod(n)

            val nBytesLe = bigIntToLittleEndian256(n)
            val rrBytesLe = bigIntToLittleEndian256(rr)

            return ByteBuffer.allocate(524)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(KEY_LENGTH_WORDS)
                .putInt(n0Inv)
                .put(nBytesLe)
                .put(rrBytesLe)
                .putInt(e)
                .array()
        }

        private fun bigIntToLittleEndian256(value: BigInteger): ByteArray {
            val bigEndian = value.toByteArray()
            val clean = if (bigEndian.size > KEY_LENGTH_BYTES && bigEndian[0] == 0.toByte()) {
                bigEndian.copyOfRange(1, bigEndian.size)
            } else {
                bigEndian
            }
            val padded = ByteArray(KEY_LENGTH_BYTES)
            val copyLen = minOf(clean.size, KEY_LENGTH_BYTES)
            System.arraycopy(clean, clean.size - copyLen, padded, KEY_LENGTH_BYTES - copyLen, copyLen)
            padded.reverse()
            return padded
        }
    }
}
