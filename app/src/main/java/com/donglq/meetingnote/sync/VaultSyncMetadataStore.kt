package com.donglq.meetingnote.sync

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Local acknowledgement metadata for a Vault-linked audio URI.
 *
 * The JSON field names and URI-derived file naming intentionally preserve the
 * existing on-device format so older installations remain readable.
 */
internal data class SyncMetadata(
    val sessionId: String,
    val revision: Long,
    val fingerprint: String? = null,
    val createdAt: Long = 0L,
    val importedAt: Long? = null,
    val eventFingerprint: String? = null
)

/**
 * Owns the small local metadata files used by VaultSessionSync.
 *
 * This class does not contact OneDrive, mutate meeting content, or delete
 * session data. It only reads/writes the existing session_sync JSON records.
 */
internal class VaultSyncMetadataStore(filesDir: File) {
    private val directory = File(filesDir, "session_sync")

    private fun metadataFile(audioUri: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(audioUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return File(directory.apply { mkdirs() }, "sync_$hash.json")
    }

    fun read(audioUri: String): SyncMetadata? = runCatching {
        val file = metadataFile(audioUri)
        if (!file.isFile) return null
        val json = JSONObject(file.readText(Charsets.UTF_8))
        SyncMetadata(
            json.getString("sessionId"),
            json.getLong("revision"),
            json.optString("fingerprint").takeIf { it.isNotBlank() },
            json.optLong("createdAt", 0L),
            json.optLong("importedAt", 0L).takeIf { it > 0L },
            json.optString("eventFingerprint").takeIf { it.isNotBlank() }
        )
    }.getOrNull()

    fun delete(audioUri: String) {
        metadataFile(audioUri).delete()
    }

    fun write(audioUri: String, metadata: SyncMetadata) {
        val file = metadataFile(audioUri)
        val temporary = File(file.parentFile, file.name + ".tmp")
        try {
            temporary.writeText(
                JSONObject().put("sessionId", metadata.sessionId)
                    .put("revision", metadata.revision)
                    .put("fingerprint", metadata.fingerprint ?: JSONObject.NULL)
                    .put("createdAt", metadata.createdAt)
                    .put("importedAt", metadata.importedAt ?: JSONObject.NULL)
                    .put("eventFingerprint", metadata.eventFingerprint ?: JSONObject.NULL).toString(),
                Charsets.UTF_8
            )
            if (!temporary.renameTo(file)) {
                file.writeText(temporary.readText(Charsets.UTF_8), Charsets.UTF_8)
                temporary.delete()
            }
        } finally {
            temporary.delete()
        }
    }
}
