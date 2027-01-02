package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultSessionManifestCodecTest {
    @Test
    fun writesCurrentManifestWithHistoricalFieldNames() {
        val workspace = JSONObject().put("title", "Cuộc họp").put("notes", "Ghi chú")
        val events = JSONArray().put(JSONObject().put("id", "event-1"))
        val manifest = VaultSessionManifestCodec.createSessionManifest(
            sessionId = "session-1",
            revision = 3L,
            createdAt = 100L,
            updatedAt = 200L,
            audioName = "meeting.m4a",
            audioLength = 4096L,
            contentFingerprint = "content-hash",
            audioFingerprint = "audio-hash",
            chunkIds = listOf("c_one", "c_two"),
            workspace = workspace,
            workspaceEvents = events,
            transcript = listOf(
                TranscriptSegment(10L, 20L, "Xin chào", "speaker-a"),
                TranscriptSegment(30L, 40L, "Tạm biệt", null)
            )
        )

        val expectedFields = setOf(
            "format", "sessionId", "revision", "createdAt", "updatedAt",
            "audioName", "audioLength", "contentFingerprint", "audioFingerprint",
            "chunkIds", "workspace", "workspaceEvents", "transcript"
        )
        assertEquals(expectedFields, manifest.keys().asSequence().toSet())
        assertEquals(expectedFields.size, manifest.length())
        val transcript = manifest.getJSONArray("transcript")
        assertEquals("speaker-a", transcript.getJSONObject(0).getString("speakerId"))
        assertTrue(transcript.getJSONObject(1).isNull("speakerId"))
        assertEquals(listOf("c_one", "c_two"), listOf(
            manifest.getJSONArray("chunkIds").getString(0),
            manifest.getJSONArray("chunkIds").getString(1)
        ))
    }

    @Test
    fun encodeDecodeRoundTripPreservesJsonPayload() {
        val manifest = JSONObject()
            .put("format", "MN-SESSION-2")
            .put("sessionId", "session-legacy")
            .put("revision", 1L)
            .put("workspace", JSONObject().put("title", "Legacy"))
        val encoded = VaultSessionManifestCodec.encode(manifest)

        assertTrue(encoded.copyOfRange(0, VaultSessionManifestCodec.magicBytes().size)
            .contentEquals(VaultSessionManifestCodec.magicBytes()))
        assertEquals(manifest.toString(), VaultSessionManifestCodec.decode(encoded).toString())
    }

    @Test
    fun decoderRetainsLegacyOptionalFieldAbsence() {
        val legacy = JSONObject()
            .put("format", "MN-SESSION-1")
            .put("sessionId", "old-session")
            .put("chunkIds", JSONArray().put("legacy-chunk"))
        val decoded = VaultSessionManifestCodec.decode(VaultSessionManifestCodec.encode(legacy))

        assertEquals("MN-SESSION-1", decoded.getString("format"))
        assertFalse(decoded.has("workspaceEvents"))
        assertFalse(decoded.has("contentFingerprint"))
    }

    @Test
    fun rejectsInvalidEnvelopeAndMalformedJson() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultSessionManifestCodec.decode("not-a-manifest".toByteArray(Charsets.UTF_8))
        }
        assertThrows(Exception::class.java) {
            VaultSessionManifestCodec.decode(VaultSessionManifestCodec.magicBytes() + "{".toByteArray())
        }
    }
}
