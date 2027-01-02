package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultTranscriptDraftStoreTest {
    @Test
    fun writesTheExistingDraftPathAndCompactJsonSchema() {
        val root = Files.createTempDirectory("vault-transcript-draft").toFile()
        try {
            val uri = "content://recordings/meeting-1"
            val segments = listOf(
                TranscriptSegment(startMs = 120L, endMs = 980L, text = "Xin chào", speakerId = "speaker-1", rawText = "Xin chao", speakerEmbedding = listOf(0.1f, 0.2f))
            )
            val store = testStore(root)

            store.save(uri, "meeting.m4a", segments, 1234L)

            val file = draftFile(root, uri)
            assertTrue(file.isFile)
            val json = JSONObject(file.readText(Charsets.UTF_8))
            assertEquals(setOf("audioUri", "audioName", "createdAt", "originalText", "segments"),
                json.keys().asSequence().toSet())
            assertEquals(uri, json.getString("audioUri"))
            assertEquals("meeting.m4a", json.getString("audioName"))
            assertEquals("Xin chào", json.getString("originalText"))
            val segment = json.getJSONArray("segments").getJSONObject(0)
            assertEquals(setOf("startMs", "endMs", "text", "speakerId"),
                segment.keys().asSequence().toSet())
            assertEquals(segments.map { it.copy(rawText = null, speakerEmbedding = null) }, store.read(uri))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun readsLegacyLocalOnlyTranscriptFieldsWithoutWritingThemBack() {
        val root = Files.createTempDirectory("vault-transcript-draft-legacy").toFile()
        try {
            val uri = "content://recordings/legacy"
            val file = draftFile(root, uri)
            file.parentFile?.mkdirs()
            file.writeText(
                JSONObject().put("audioUri", uri)
                    .put("segments", JSONArray().put(
                        JSONObject().put("startMs", 10L).put("endMs", 20L)
                            .put("text", "legacy").put("speakerId", "speaker-2")
                            .put("rawText", "legacy raw").put("speakerEmbedding", JSONArray().put(0.25).put(-0.5))
                    )).toString(),
                Charsets.UTF_8
            )

            val segment = VaultTranscriptDraftStore(root).read(uri).single()
            assertEquals("legacy raw", segment.rawText)
            assertEquals(listOf(0.25f, -0.5f), segment.speakerEmbedding)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsDraftWhoseStoredAudioUriDoesNotMatchTheRequestedUri() {
        val root = Files.createTempDirectory("vault-transcript-draft-uri").toFile()
        try {
            val requested = "content://recordings/requested"
            val file = draftFile(root, requested)
            file.parentFile?.mkdirs()
            file.writeText(JSONObject().put("audioUri", "content://recordings/other").toString(), Charsets.UTF_8)

            assertTrue(VaultTranscriptDraftStore(root).read(requested).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    private fun testStore(root: File) = VaultTranscriptDraftStore(
        root,
        readText = { it.readText(Charsets.UTF_8) },
        writeText = { file, text -> file.writeText(text, Charsets.UTF_8) }
    )

    private fun draftFile(root: File, uri: String): File {
        val key = MessageDigest.getInstance("SHA-256")
            .digest(uri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return File(File(root, "transcripts"), "draft_$key.json")
    }
}
