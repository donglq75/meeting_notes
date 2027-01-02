package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest

class SessionFingerprintEngineTest {
    @Test
    fun preservesHistoricalCombinedDigestByteOrder() {
        val audio = byteArrayOf(1, 2, 3, 4)
        val workspace = """{"title":"legacy"}""".toByteArray(Charsets.UTF_8)
        val transcript = listOf(
            TranscriptSegment(10L, 25L, "Xin chào", "speaker-a"),
            TranscriptSegment(30L, 42L, "Nội dung", null)
        )

        val expected = MessageDigest.getInstance("SHA-256").apply {
            update(audio)
            update(workspace)
            transcript.forEach { segment ->
                update(segment.startMs.toString().toByteArray(Charsets.US_ASCII))
                update(segment.endMs.toString().toByteArray(Charsets.US_ASCII))
                update(segment.text.toByteArray(Charsets.UTF_8))
                update((segment.speakerId ?: "").toByteArray(Charsets.UTF_8))
            }
        }.digest().joinToString("") { "%02x".format(it) }

        val actual = computeSessionFingerprint(audio, workspace, transcript)

        assertEquals(expected, actual.combinedFingerprint)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(audio).joinToString("") { "%02x".format(it) }, actual.audioFingerprint)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(workspace).joinToString("") { "%02x".format(it) }, actual.workspaceFingerprint)
    }

    @Test
    fun emptyTranscriptKeepsCombinedHashAsAudioThenWorkspace() {
        val audio = byteArrayOf(9, 8, 7)
        val workspace = "{}".toByteArray(Charsets.UTF_8)
        val expected = MessageDigest.getInstance("SHA-256").digest(audio + workspace)
            .joinToString("") { "%02x".format(it) }

        assertEquals(expected, computeSessionFingerprint(audio, workspace, emptyList()).combinedFingerprint)
    }
}
