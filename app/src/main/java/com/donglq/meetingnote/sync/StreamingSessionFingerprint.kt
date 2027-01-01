package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import java.io.InputStream
import java.security.MessageDigest

/** Component and combined hashes computed without retaining the complete audio in memory. */
internal data class SessionFingerprintDigests(
    val combinedFingerprint: String,
    val audioFingerprint: String,
    val workspaceFingerprint: String,
    val transcriptFingerprint: String
)

/**
 * Preserve the historical digest byte order:
 * audio bytes, canonical workspace JSON bytes, then each transcript field in order.
 */
internal fun computeStreamingSessionFingerprint(
    audio: InputStream,
    workspaceBytes: ByteArray,
    transcript: List<TranscriptSegment>
): SessionFingerprintDigests {
    val audioDigest = MessageDigest.getInstance("SHA-256")
    val workspaceDigest = MessageDigest.getInstance("SHA-256")
    val transcriptDigest = MessageDigest.getInstance("SHA-256")
    val combinedDigest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    try {
        audio.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                // Defensive progress guarantee for unusual InputStreams returning zero.
                val count = if (read == 0) {
                    val single = input.read()
                    if (single < 0) break
                    buffer[0] = single.toByte()
                    1
                } else read
                audioDigest.update(buffer, 0, count)
                combinedDigest.update(buffer, 0, count)
            }
        }
        workspaceDigest.update(workspaceBytes)
        combinedDigest.update(workspaceBytes)
        transcript.forEach { segment ->
            val parts = arrayOf(
                segment.startMs.toString().toByteArray(Charsets.US_ASCII),
                segment.endMs.toString().toByteArray(Charsets.US_ASCII),
                segment.text.toByteArray(Charsets.UTF_8),
                (segment.speakerId ?: "").toByteArray(Charsets.UTF_8)
            )
            parts.forEach { part ->
                transcriptDigest.update(part)
                combinedDigest.update(part)
            }
        }
        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
        return SessionFingerprintDigests(
            combinedFingerprint = hex(combinedDigest.digest()),
            audioFingerprint = hex(audioDigest.digest()),
            workspaceFingerprint = hex(workspaceDigest.digest()),
            transcriptFingerprint = hex(transcriptDigest.digest())
        )
    } finally {
        buffer.fill(0)
    }
}
