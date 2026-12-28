package com.donglq.meetingnote.core.asr

import java.io.File

/**
 * One detected speaker turn on the source recording timeline.
 *
 * Times are milliseconds from the beginning of the original recording. Speaker IDs
 * are anonymous cluster IDs (for example, "speaker-0"), not attendee identities.
 */
data class SpeakerTurn(
    val startMs: Long,
    val endMs: Long,
    val speakerId: String,
    val confidence: Float = 1f
) {
    init {
        require(startMs >= 0L) { "Speaker turn start must not be negative." }
        require(endMs > startMs) { "Speaker turn end must be after its start." }
        require(speakerId.isNotBlank()) { "Speaker ID must not be blank." }
        require(confidence in 0f..1f) { "Speaker confidence must be between 0 and 1." }
    }
}

/**
 * Offline speaker diarization boundary.
 *
 * The input is a temporary, app-private, mono PCM16LE file at 16 kHz. Implementations
 * must not upload audio or retain it after the call. Returned timestamps refer to the
 * original recording, not to a cropped processing window.
 */
interface SpeakerDiarizationEngine {
    val engineId: String
    val engineVersion: String

    suspend fun diarize(pcm16kMono: File, onProgress: (Float) -> Unit = {}): List<SpeakerTurn>
}

/**
 * Adds a speaker ID only when one speaker clearly dominates the transcript interval.
 * Broad ASR chunks that contain multiple speakers remain unlabelled rather than being
 * assigned a misleading speaker. This is especially important until ASR word/phrase
 * timestamps are available.
 */
object SpeakerTranscriptAligner {
    fun align(
        segments: List<TranscriptSegment>,
        turns: List<SpeakerTurn>,
        minimumCoverage: Float = 0.60f,
        dominanceRatio: Float = 1.50f,
        minimumConfidence: Float = 0.35f
    ): List<TranscriptSegment> {
        require(minimumCoverage in 0f..1f)
        require(dominanceRatio >= 1f)
        require(minimumConfidence in 0f..1f)

        return segments.map { segment ->
            val duration = (segment.endMs - segment.startMs).coerceAtLeast(0L)
            if (duration == 0L) return@map segment.copy(speakerId = null)

            val overlapBySpeaker = turns.asSequence()
                .filter { it.confidence >= minimumConfidence }
                .mapNotNull { turn ->
                    val overlap = minOf(segment.endMs, turn.endMs) -
                        maxOf(segment.startMs, turn.startMs)
                    if (overlap <= 0L) null else turn.speakerId to overlap
                }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, overlaps) -> overlaps.sum() }
                .entries
                .sortedByDescending { it.value }

            val best = overlapBySpeaker.firstOrNull()
            val second = overlapBySpeaker.getOrNull(1)
            val coverage = (best?.value ?: 0L).toFloat() / duration.toFloat()
            val clearlyDominant = second == null ||
                best!!.value.toFloat() >= second.value.toFloat() * dominanceRatio

            val detectedSpeakerId = best?.key.takeIf {
                best != null && coverage >= minimumCoverage && clearlyDominant
            }
            // Preserve a user-assigned speaker label when diarization has no safe match.
            segment.copy(speakerId = detectedSpeakerId ?: segment.speakerId)
        }
    }
}
