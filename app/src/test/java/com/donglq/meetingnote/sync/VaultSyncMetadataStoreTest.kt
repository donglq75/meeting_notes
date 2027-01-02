package com.donglq.meetingnote.sync

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultSyncMetadataStoreTest {
    @Test
    fun roundTripsEveryExistingMetadataFieldWithoutChangingTheJsonSchema() {
        val root = Files.createTempDirectory("vault-sync-metadata").toFile()
        try {
            val store = VaultSyncMetadataStore(root)
            val audioUri = "content://provider/recordings/meeting-123"
            val expected = SyncMetadata(
                sessionId = "session-abc",
                revision = 17L,
                fingerprint = "a".repeat(64),
                createdAt = 1_735_000_000_000L,
                importedAt = 1_735_000_100_000L,
                eventFingerprint = "b".repeat(64)
            )

            assertNull(store.read(audioUri))
            store.write(audioUri, expected)

            assertEquals(expected, store.read(audioUri))
            val file = metadataFile(root, audioUri)
            val json = JSONObject(file.readText(Charsets.UTF_8))
            assertEquals(
                setOf("sessionId", "revision", "fingerprint", "createdAt", "importedAt", "eventFingerprint"),
                json.keys().asSequence().toSet()
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun deletesOnlyTheMetadataRecordForTheRequestedAudioUri() {
        val root = Files.createTempDirectory("vault-sync-metadata-delete").toFile()
        try {
            val store = VaultSyncMetadataStore(root)
            val firstUri = "content://provider/first-audio"
            val secondUri = "content://provider/second-audio"
            store.write(firstUri, SyncMetadata("first-session", 1L))
            store.write(secondUri, SyncMetadata("second-session", 2L))

            store.delete(firstUri)

            assertNull(store.read(firstUri))
            assertEquals("second-session", store.read(secondUri)?.sessionId)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun readsExistingMetadataWithNullableLegacyFields() {
        val root = Files.createTempDirectory("vault-sync-metadata-legacy").toFile()
        try {
            val audioUri = "content://provider/legacy-audio"
            val file = metadataFile(root, audioUri)
            file.parentFile?.mkdirs()
            file.writeText(
                JSONObject()
                    .put("sessionId", "legacy-session")
                    .put("revision", 3L)
                    .put("fingerprint", JSONObject.NULL)
                    .put("createdAt", 123L)
                    .put("importedAt", JSONObject.NULL)
                    .toString(),
                Charsets.UTF_8
            )

            assertEquals(
                SyncMetadata("legacy-session", 3L, null, 123L, null, null),
                VaultSyncMetadataStore(root).read(audioUri)
            )
        } finally {
            root.deleteRecursively()
        }
    }

    private fun metadataFile(root: File, audioUri: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(audioUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return File(File(root, "session_sync"), "sync_$hash.json")
    }
}
