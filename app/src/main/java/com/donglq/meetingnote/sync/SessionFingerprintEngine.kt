package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import java.security.MessageDigest

/** Combined and component hashes for one authenticated meeting payload. */
internal data class SessionFingerprintBreakdown(
    val combinedFingerprint: String,
    val audioFingerprint: String,
    val workspaceFingerprint: String,
    val transcriptFingerprint: String
)

/**
 * Computes the historical payload fingerprint from already canonicalized workspace
 * bytes. The combined digest byte order is audio, workspace JSON, then transcript
 * fields (start, end, text, speaker), exactly as used by older Vault manifests.
 */
internal fun computeSessionFingerprint(
    audio: ByteArray,
    workspaceBytes: ByteArray,
    transcript: List<TranscriptSegment>
): SessionFingerprintBreakdown {
    val transcriptDigest = MessageDigest.getInstance("SHA-256")
    val combinedDigest = MessageDigest.getInstance("SHA-256")
    combinedDigest.update(audio)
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
    val audioHash = MessageDigest.getInstance("SHA-256").digest(audio)
    val workspaceHash = MessageDigest.getInstance("SHA-256").digest(workspaceBytes)
    return try {
        SessionFingerprintBreakdown(
            combinedFingerprint = hex(combinedDigest.digest()),
            audioFingerprint = hex(audioHash),
            workspaceFingerprint = hex(workspaceHash),
            transcriptFingerprint = hex(transcriptDigest.digest())
        )
    } finally {
        audioHash.fill(0)
        workspaceHash.fill(0)
    }
}
