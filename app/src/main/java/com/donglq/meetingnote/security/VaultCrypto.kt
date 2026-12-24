package com.donglq.meetingnote.security

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Versioned client-side vault cryptography.
 *
 * Recovery keys are high-entropy random material, not user-chosen passwords.
 * The caller is responsible for storing the returned recovery key safely and
 * for protecting any unwrapped DEK with Android Keystore before persistence.
 */
internal object VaultCrypto {
    private const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val RECOVERY_PREFIX = "MN-RK1-"
    private val random = SecureRandom()
    private val magic = byteArrayOf(0x4d, 0x4e, 0x45, 0x4e, 0x43, 0x30, 0x30, 0x31) // MNENC001

    data class RecoveryMaterial(val recoveryKey: String, val dataKey: ByteArray)

    fun createVault(): RecoveryMaterial {
        val dataKey = ByteArray(KEY_BYTES).also(random::nextBytes)
        val rawRecovery = ByteArray(KEY_BYTES).also(random::nextBytes)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(RECOVERY_PREFIX.toByteArray(Charsets.US_ASCII) + rawRecovery)
        val checksum = digest.copyOfRange(0, 4)
        val payload = rawRecovery + checksum
        val encoded = try {
            Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
        } finally {
            digest.fill(0)
            checksum.fill(0)
            payload.fill(0)
            rawRecovery.fill(0)
        }
        return RecoveryMaterial(RECOVERY_PREFIX + encoded, dataKey)
    }

    fun parseRecoveryKey(value: String): ByteArray {
        require(value.startsWith(RECOVERY_PREFIX)) { "Recovery Key không đúng định dạng." }
        val encoded = value.removePrefix(RECOVERY_PREFIX).replace(" ", "")
        val decoded = try {
            Base64.getUrlDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Recovery Key không hợp lệ.")
        }
        if (decoded.size != KEY_BYTES + 4) {
            decoded.fill(0)
            throw IllegalArgumentException("Recovery Key không đủ độ dài.")
        }
        val raw = decoded.copyOfRange(0, KEY_BYTES)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(RECOVERY_PREFIX.toByteArray(Charsets.US_ASCII) + raw)
        val expected = digest.copyOfRange(0, 4)
        val actual = decoded.copyOfRange(KEY_BYTES, KEY_BYTES + 4)
        return try {
            require(MessageDigest.isEqual(expected, actual)) { "Recovery Key bị sai hoặc nhập nhầm ký tự." }
            raw
        } catch (error: Throwable) {
            raw.fill(0)
            throw error
        } finally {
            decoded.fill(0)
            digest.fill(0)
            expected.fill(0)
            actual.fill(0)
        }
    }

    fun wrapDataKey(dataKey: ByteArray, recoveryKey: String): ByteArray {
        require(dataKey.size == KEY_BYTES) { "Vault key phải có 256-bit." }
        val recoveryBytes = parseRecoveryKey(recoveryKey)
        return try {
            encrypt(recoveryBytes, dataKey, "MeetingNote:VaultDEK:v1".toByteArray(Charsets.UTF_8))
        } finally {
            recoveryBytes.fill(0)
        }
    }

    fun unwrapDataKey(wrappedDataKey: ByteArray, recoveryKey: String): ByteArray {
        val recoveryBytes = parseRecoveryKey(recoveryKey)
        return try {
            val dataKey = decrypt(recoveryBytes, wrappedDataKey, "MeetingNote:VaultDEK:v1".toByteArray(Charsets.UTF_8))
            if (dataKey.size != KEY_BYTES) {
                dataKey.fill(0)
                error("Vault key không hợp lệ.")
            }
            dataKey
        } finally {
            recoveryBytes.fill(0)
        }
    }

    fun encryptObject(dataKey: ByteArray, plaintext: ByteArray, associatedData: ByteArray): ByteArray =
        encrypt(dataKey, plaintext, associatedData)

    fun decryptObject(dataKey: ByteArray, envelope: ByteArray, associatedData: ByteArray): ByteArray =
        decrypt(dataKey, envelope, associatedData)

    private fun encrypt(key: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        require(key.size == KEY_BYTES) { "Khóa mã hóa phải có 256-bit." }
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return try {
            ByteBuffer.allocate(magic.size + 1 + NONCE_BYTES + ciphertext.size)
                .put(magic).put(1.toByte()).put(nonce).put(ciphertext).array()
        } finally {
            nonce.fill(0)
            ciphertext.fill(0)
        }
    }

    private fun decrypt(key: ByteArray, envelope: ByteArray, aad: ByteArray): ByteArray {
        require(key.size == KEY_BYTES) { "Khóa mã hóa phải có 256-bit." }
        require(envelope.size >= magic.size + 1 + NONCE_BYTES + 16) { "Dữ liệu mã hóa bị thiếu." }
        val buffer = ByteBuffer.wrap(envelope)
        val actualMagic = ByteArray(magic.size).also(buffer::get)
        require(actualMagic.contentEquals(magic)) { "Không nhận diện được định dạng vault." }
        require(buffer.get().toInt() == 1) { "Phiên bản mã hóa không được hỗ trợ." }
        val nonce = ByteArray(NONCE_BYTES).also(buffer::get)
        val ciphertext = ByteArray(buffer.remaining()).also(buffer::get)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return try {
            cipher.doFinal(ciphertext)
        } catch (error: AEADBadTagException) {
            throw SecurityException("Không xác thực được dữ liệu: sai khóa hoặc dữ liệu đã bị thay đổi.", error)
        } finally {
            nonce.fill(0)
            ciphertext.fill(0)
        }
    }
}
