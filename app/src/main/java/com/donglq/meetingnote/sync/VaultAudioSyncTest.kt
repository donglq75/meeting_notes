package com.donglq.meetingnote.sync

import android.content.Context
import android.net.Uri
import com.donglq.meetingnote.security.LocalVaultStore
import com.donglq.meetingnote.security.VaultCrypto
import com.donglq.meetingnote.sync.provider.OneDriveGraphStorageProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * Explicit, user-triggered end-to-end test for a harmless recording.
 *
 * Only AES-GCM ciphertext and a random object ID leave the device. The
 * encrypted payload has a private marker so another device can find this
 * test object without exposing a filename, title, or index in OneDrive.
 */
internal class VaultAudioSyncTest(
    context: Context,
    private val accessToken: suspend () -> String
) {
    private val appContext = context.applicationContext
    private val vault = LocalVaultStore(appContext)

    suspend fun uploadRecording(uri: Uri): String = withContext(Dispatchers.IO) {
        check(vault.hasVault()) { "Thiết bị chưa thiết lập kho mã hóa." }
        val audio = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Không đọc được bản ghi đã chọn.")
        require(audio.isNotEmpty()) { "Bản ghi âm đang rỗng." }

        val key = vault.unlockOnThisDevice()
        val payload = ByteArray(MARKER.size + 4 + audio.size)
        val encrypted: ByteArray
        val objectId = ByteArray(24).also(SecureRandom()::nextBytes)
            .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        try {
            MARKER.copyInto(payload)
            val length = audio.size
            payload[MARKER.size] = (length ushr 24).toByte()
            payload[MARKER.size + 1] = (length ushr 16).toByte()
            payload[MARKER.size + 2] = (length ushr 8).toByte()
            payload[MARKER.size + 3] = length.toByte()
            audio.copyInto(payload, MARKER.size + 4)
            encrypted = VaultCrypto.encryptObject(key, payload, AAD)
            val provider = OneDriveGraphStorageProvider(accessToken)
            try {
                provider.uploadObject(objectId, encrypted)
            } finally {
                encrypted.fill(0)
                provider.close()
            }
        } finally {
            key.fill(0)
            audio.fill(0)
            payload.fill(0)
        }
        objectId
    }

    suspend fun restoreRecording(): File = withContext(Dispatchers.IO) {
        check(vault.hasVault()) { "Thiết bị chưa thiết lập hoặc khôi phục kho mã hóa." }
        val key = vault.unlockOnThisDevice()
        val provider = OneDriveGraphStorageProvider(accessToken)
        try {
            var token: String? = null
            do {
                val page = provider.listObjects(token)
                for (remote in page.objects) {
                    val ciphertext = runCatching { provider.downloadObject(remote.objectId) }.getOrNull()
                        ?: continue
                    val plaintext = try {
                        VaultCrypto.decryptObject(key, ciphertext, AAD)
                    } catch (_: Exception) {
                        ciphertext.fill(0)
                        continue
                    }
                    ciphertext.fill(0)
                    try {
                        if (plaintext.size < MARKER.size + 4 ||
                            !plaintext.copyOfRange(0, MARKER.size).contentEquals(MARKER)
                        ) continue
                        val offset = MARKER.size
                        val length = ((plaintext[offset].toInt() and 0xff) shl 24) or
                            ((plaintext[offset + 1].toInt() and 0xff) shl 16) or
                            ((plaintext[offset + 2].toInt() and 0xff) shl 8) or
                            (plaintext[offset + 3].toInt() and 0xff)
                        require(length > 0 && length == plaintext.size - MARKER.size - 4) {
                            "Object thử nghiệm không toàn vẹn."
                        }
                        val outputDir = File(appContext.filesDir, "recordings").apply { mkdirs() }
                        val output = File(outputDir, "VaultRestore_${System.currentTimeMillis()}.m4a")
                        output.writeBytes(plaintext.copyOfRange(offset + 4, plaintext.size))
                        return@withContext output
                    } finally {
                        plaintext.fill(0)
                    }
                }
                token = page.continuationToken
            } while (token != null)
            error("Chưa tìm thấy bản ghi thử nghiệm có thể giải mã. Hãy tải bản ghi từ điện thoại lên trước.")
        } finally {
            key.fill(0)
            provider.close()
        }
    }

    private companion object {
        private val MARKER = "MN-AUDIO-SYNC-TEST-V1".toByteArray(Charsets.US_ASCII)
        private val AAD = "MeetingNote:EncryptedAudioSyncTest:v1".toByteArray(Charsets.US_ASCII)
    }
}
