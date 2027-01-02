package com.donglq.meetingnote.sync

import com.donglq.meetingnote.sync.provider.RemoteObject
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * Disk cache for encrypted Vault manifest payloads.
 *
 * Cache entries contain ciphertext only and are reusable only when the Graph
 * eTag matches. Missing eTags, stale entries and corrupt files are cache misses.
 */
internal class VaultEncryptedManifestCache(filesDir: File) {
    private val directory = File(filesDir, "remote_manifest_cache")

    private fun cacheFile(remote: RemoteObject): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(remote.objectId.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        return File(directory.apply { mkdirs() }, "$digest.json")
    }

    fun read(remote: RemoteObject): ByteArray? {
        val eTag = remote.revision?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val file = cacheFile(remote)
            if (!file.isFile) return null
            val json = JSONObject(file.readText(Charsets.UTF_8))
            if (json.optString("eTag") != eTag) return null
            Base64.getDecoder().decode(json.getString("ciphertext"))
        }.getOrNull()
    }

    fun write(remote: RemoteObject, ciphertext: ByteArray) {
        val eTag = remote.revision?.takeIf { it.isNotBlank() } ?: return
        val file = cacheFile(remote)
        val temporary = File(file.parentFile, file.name + ".tmp")
        try {
            temporary.writeText(
                JSONObject().put("eTag", eTag)
                    .put("ciphertext", Base64.getEncoder().encodeToString(ciphertext)).toString(),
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
