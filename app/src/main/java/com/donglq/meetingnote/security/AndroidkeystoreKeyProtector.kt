package com.donglq.meetingnote.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protects a vault DEK on this Android device.
 *
 * Persist only the returned ciphertext blob in app-private storage. The AES key
 * itself remains non-exportable in Android Keystore and is device-specific.
 */
internal class AndroidKeystoreKeyProtector {
    fun protect(alias: String, dataKey: ByteArray): ByteArray {
        require(dataKey.size == 32) { "Vault key phải có 256-bit." }
        val key = getOrCreateKey(alias)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(dataKey)
        val nonce = cipher.iv
        require(nonce.size == 12) { "Android Keystore trả về nonce không hợp lệ." }
        return ByteBuffer.allocate(1 + nonce.size + encrypted.size)
            .put(1.toByte()).put(nonce).put(encrypted).array()
    }

    fun unprotect(alias: String, protectedKey: ByteArray): ByteArray {
        require(protectedKey.size >= 1 + 12 + 16) { "Bản khóa local bị thiếu dữ liệu." }
        val buffer = ByteBuffer.wrap(protectedKey)
        require(buffer.get().toInt() == 1) { "Phiên bản khóa local không được hỗ trợ." }
        val nonce = ByteArray(12).also(buffer::get)
        val encrypted = ByteArray(buffer.remaining()).also(buffer::get)
        val key = getExistingKey(alias)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        return cipher.doFinal(encrypted).also {
            require(it.size == 32) { "Vault key local không hợp lệ." }
        }
    }

    fun delete(alias: String) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) store.deleteEntry(alias)
    }

    private fun getOrCreateKey(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun getExistingKey(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey
            ?: throw IllegalStateException("Không tìm thấy khóa bảo vệ vault trên thiết bị này.")
    }
}
