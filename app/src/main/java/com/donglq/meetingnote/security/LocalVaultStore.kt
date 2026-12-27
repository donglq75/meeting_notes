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
        var localWrapped: ByteArray? = null
        var recoveryEnvelope: ByteArray? = null
        try {
            val wrapped = protector.protect(alias, material.dataKey)
            localWrapped = wrapped
            val envelope = VaultCrypto.wrapDataKey(material.dataKey, material.recoveryKey)
            recoveryEnvelope = envelope
            writeAtomically(localKeyFile, wrapped)
            writeAtomically(recoveryEnvelopeFile, envelope)
            return CreatedVault(material.recoveryKey, envelope.copyOf())
        } catch (error: Throwable) {
            localKeyFile.delete()
            recoveryEnvelopeFile.delete()
            protector.delete(alias)
            throw error
        } finally {
            localWrapped?.fill(0)
            recoveryEnvelope?.fill(0)
            material.dataKey.fill(0)
        }
    }

    @Synchronized
    fun unlockOnThisDevice(): ByteArray {
        check(localKeyFile.isFile) { "Thiết bị chưa có khóa vault cục bộ." }
        val wrapped = localKeyFile.readBytes()
        return try {
            protector.unprotect(alias, wrapped)
        } finally {
            wrapped.fill(0)
        }
    }

    @Synchronized
    fun restoreWithRecoveryKey(recoveryEnvelope: ByteArray, recoveryKey: String) {
        check(!localKeyFile.exists()) {
            "Thiết bị đã có vault cục bộ. Không ghi đè khóa hiện tại."
        }
        require(recoveryEnvelope.size == 69) { "Tệp recovery envelope không đúng định dạng hoặc đã bị thay đổi." }
        val dataKey = VaultCrypto.unwrapDataKey(recoveryEnvelope, recoveryKey)
        var localWrapped: ByteArray? = null
        try {
            val wrapped = protector.protect(alias, dataKey)
            localWrapped = wrapped
            writeAtomically(localKeyFile, wrapped)
            writeAtomically(recoveryEnvelopeFile, recoveryEnvelope)
        } catch (error: Throwable) {
            localKeyFile.delete()
            recoveryEnvelopeFile.delete()
            protector.delete(alias)
            throw error
        } finally {
            localWrapped?.fill(0)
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
