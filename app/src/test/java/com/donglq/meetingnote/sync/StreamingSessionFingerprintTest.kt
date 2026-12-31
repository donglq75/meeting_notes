package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingSessionFingerprintTest {
    @Test
    fun streamingDigestsAreByteForByteCompatibleWithHistoricalByteArrayAlgorithm() {
        val audio = ByteArray(190_123) { index -> ((index * 31 + 17) and 0xff).toByte() }
        val workspace = """{"title":"Biên bản họp","notes":"Quyết định ✓","keywords":"mnote"}"""
            .toByteArray(Charsets.UTF_8)
        val transcript = listOf(
            TranscriptSegment(0L, 1_250L, "Xin chào", "speaker-1"),
            TranscriptSegment(1_251L, 2_700L, "Nội dung 🎙", null),
            TranscriptSegment(2_701L, 4_000L, "Kết luận", "speaker-2")
        )

        val expected = historicalDigests(audio, workspace, transcript)
        val actual = computeStreamingSessionFingerprint(
            ByteArrayInputStream(audio), workspace, transcript
        )

        assertEquals(expected, actual)
    }

    @Test
    fun zeroLengthReadsCannotCauseAStreamingHashLoopOrLoseBytes() {
        val audio = ByteArray(140_000) { index -> (index xor 0x5a).toByte() }
        val workspace = "{\"title\":\"zero-read\"}".toByteArray(Charsets.UTF_8)
        val transcript = listOf(TranscriptSegment(10L, 20L, "đủ byte", "speaker"))
        val expected = historicalDigests(audio, workspace, transcript)
        var returnZero = true
        val unusualStream = object : FilterInputStream(ByteArrayInputStream(audio)) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (returnZero) {
                    returnZero = false
                    return 0
                }
                returnZero = true
                return super.read(buffer, offset, length)
            }
        }

        val actual = computeStreamingSessionFingerprint(unusualStream, workspace, transcript)

        assertEquals(expected, actual)
    }

    private fun historicalDigests(
        audio: ByteArray,
        workspace: ByteArray,
        transcript: List<TranscriptSegment>
    ): SessionFingerprintDigests {
        val audioDigest = MessageDigest.getInstance("SHA-256").digest(audio)
        val workspaceDigest = MessageDigest.getInstance("SHA-256").digest(workspace)
        val transcriptDigest = MessageDigest.getInstance("SHA-256")
        val combinedDigest = MessageDigest.getInstance("SHA-256")
        combinedDigest.update(audio)
        combinedDigest.update(workspace)
        transcript.forEach { segment ->
            listOf(
                segment.startMs.toString().toByteArray(Charsets.US_ASCII),
                segment.endMs.toString().toByteArray(Charsets.US_ASCII),
                segment.text.toByteArray(Charsets.UTF_8),
                (segment.speakerId ?: "").toByteArray(Charsets.UTF_8)
            ).forEach { part ->
                transcriptDigest.update(part)
                combinedDigest.update(part)
            }
        }
        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
        return SessionFingerprintDigests(
            combinedFingerprint = hex(combinedDigest.digest()),
            audioFingerprint = hex(audioDigest),
            workspaceFingerprint = hex(workspaceDigest),
            transcriptFingerprint = hex(transcriptDigest.digest())
        )
    }
}
