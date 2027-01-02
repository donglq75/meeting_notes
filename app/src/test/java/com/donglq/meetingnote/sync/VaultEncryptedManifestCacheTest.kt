package com.donglq.meetingnote.sync

import com.donglq.meetingnote.sync.provider.RemoteObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultEncryptedManifestCacheTest {
    @Test
    fun roundTripsCiphertextUsingTheExistingCacheFileSchema() {
        val root = Files.createTempDirectory("vault-manifest-cache").toFile()
        try {
            val cache = VaultEncryptedManifestCache(root)
            val remote = remote("opaque-object-1", "etag-1")
            val ciphertext = byteArrayOf(0, 1, 2, 3, -1, 42)

            assertNull(cache.read(remote))
            cache.write(remote, ciphertext)

            assertArrayEquals(ciphertext, cache.read(remote))
            val json = JSONObject(cacheFile(root, remote).readText(Charsets.UTF_8))
            assertEquals(setOf("eTag", "ciphertext"), json.keys().asSequence().toSet())
            assertEquals("etag-1", json.getString("eTag"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun changedOrMissingEtagNeverReusesCachedCiphertext() {
        val root = Files.createTempDirectory("vault-manifest-cache-etag").toFile()
        try {
            val cache = VaultEncryptedManifestCache(root)
            val ciphertext = byteArrayOf(9, 8, 7)
            cache.write(remote("opaque-object-2", "etag-old"), ciphertext)

            assertNull(cache.read(remote("opaque-object-2", "etag-new")))
            assertNull(cache.read(remote("opaque-object-2", null)))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun corruptCacheEntryFallsBackToCacheMiss() {
        val root = Files.createTempDirectory("vault-manifest-cache-corrupt").toFile()
        try {
            val remote = remote("opaque-object-3", "etag-3")
            cacheFile(root, remote).apply {
                parentFile?.mkdirs()
                writeText("{not-json", Charsets.UTF_8)
            }

            assertNull(VaultEncryptedManifestCache(root).read(remote))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun remote(objectId: String, revision: String?) =
        RemoteObject(objectId, revision, 12L, null)

    private fun cacheFile(root: File, remote: RemoteObject): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(remote.objectId.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        return File(File(root, "remote_manifest_cache"), "$digest.json")
    }
}
