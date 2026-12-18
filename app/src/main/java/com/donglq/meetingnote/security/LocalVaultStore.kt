package com.donglq.meetingnote.security

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom

/**
 * Stores only a Keystore-wrapped DEK on this device.
 * The recovery envelope contains only an encrypted DEK and is safe to upload
 * as part of the encrypted vault header.
 */
internal class LocalVaultStore(context: Context) {
    data class CreatedVault(
        val recoveryKey: String,
        val recoveryEnvelope: ByteArray
    )

    private val directory = File(context.noBackupFilesDir, "meetingnote_vault").apply {
        if (!exists() && !mkdirs()) error("Không tạo được vùng lưu vault.")
    }
    private val protector = AndroidKeystoreKeyProtector()
    private val alias = "meetingnote.vault.dek.v1"
    private val localKeyFile = File(directory, "local_dek.bin")
    private val recoveryEnvelopeFile = File(directory, "recovery_envelope.bin")

    fun hasVault(): Boolean = localKeyFile.isFile && recoveryEnvelopeFile.isFile

    @Synchronized
    fun createVault(): CreatedVault {
        check(!localKeyFile.exists() && !recoveryEnvelopeFile.exists()) {
            "Thiết bị đã có vault. Không ghi đè dữ liệu hiện tại."
        }
        val material = VaultCrypto.createVault()
        try {
            val localWrapped = protector.protect(alias, material.dataKey)
            val recoveryEnvelope = VaultCrypto.wrapDataKey(material.dataKey, material.recoveryKey)
            writeAtomically(localKeyFile, localWrapped)
            writeAtomically(recoveryEnvelopeFile, recoveryEnvelope)
            localWrapped.fill(0)
            return CreatedVault(material.recoveryKey, recoveryEnvelope.copyOf())
        } catch (error: Throwable) {
            localKeyFile.delete()
            recoveryEnvelopeFile.delete()
            protector.delete(alias)
            throw error
        } finally {
            material.dataKey.fill(0)
        }
    }

    @Synchronized
    fun unlockOnThisDevice(): ByteArray {
        check(localKeyFile.isFile) { "Thiết bị chưa có khóa vault cục bộ." }
        return protector.unprotect(alias, localKeyFile.readBytes())
    }

    @Synchronized
    fun restoreWithRecoveryKey(recoveryEnvelope: ByteArray, recoveryKey: String) {
        check(!localKeyFile.exists()) {
            "Thiết bị đã có vault cục bộ. Không ghi đè khóa hiện tại."
        }
        require(recoveryEnvelope.size == 69) { "Tệp recovery envelope không đúng định dạng hoặc đã bị thay đổi." }
        val dataKey = VaultCrypto.unwrapDataKey(recoveryEnvelope, recoveryKey)
        try {
            val localWrapped = protector.protect(alias, dataKey)
            writeAtomically(localKeyFile, localWrapped)
            writeAtomically(recoveryEnvelopeFile, recoveryEnvelope)
            localWrapped.fill(0)
        } catch (error: Throwable) {
            localKeyFile.delete()
            recoveryEnvelopeFile.delete()
            protector.delete(alias)
            throw error
        } finally {
            dataKey.fill(0)
        }
    }

    fun readRecoveryEnvelope(): ByteArray {
        check(recoveryEnvelopeFile.isFile) { "Không tìm thấy vault recovery envelope." }
        return recoveryEnvelopeFile.readBytes()
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val temporary = File(directory, "${target.name}.${SecureRandom().nextLong().toString(16)}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            if (!temporary.renameTo(target)) {
                throw IllegalStateException("Không thể lưu an toàn tệp vault.")
            }
        } finally {
            temporary.delete()
        }
    }
}
