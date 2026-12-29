package com.donglq.meetingnote.core.asr

import java.io.File

/** One detected speaker turn on the source recording timeline. */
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

interface SpeakerDiarizationEngine {
    val engineId: String
    val engineVersion: String
    suspend fun diarize(pcm16kMono: File, onProgress: (Float) -> Unit = {}): List<SpeakerTurn>
}

/** Diagnostic for one ASR interval; contains timing/metadata only, never transcript text. */
data class SpeakerAlignmentDiagnostic(
    val startMs: Long,
    val endMs: Long,
    val speakerId: String?,
    val bestSpeakerId: String?,
    val bestOverlapMs: Long,
    val secondOverlapMs: Long,
    val coveragePercent: Int,
    val reason: String
)

data class SpeakerAlignmentResult(
    val segments: List<TranscriptSegment>,
    val diagnostics: List<SpeakerAlignmentDiagnostic>
)

/**
 * Aligns broad ASR intervals conservatively. Diagnostics explain why a segment
 * was or was not labelled, without logging the recognized words.
 */
object SpeakerTranscriptAligner {
    fun align(
        segments: List<TranscriptSegment>,
        turns: List<SpeakerTurn>,
        minimumCoverage: Float = 0.60f,
        dominanceRatio: Float = 1.50f,
        minimumConfidence: Float = 0.35f
    ): List<TranscriptSegment> =
        alignWithDiagnostics(segments, turns, minimumCoverage, dominanceRatio, minimumConfidence).segments

    fun alignWithDiagnostics(
        segments: List<TranscriptSegment>,
        turns: List<SpeakerTurn>,
        minimumCoverage: Float = 0.60f,
        dominanceRatio: Float = 1.50f,
        minimumConfidence: Float = 0.35f
    ): SpeakerAlignmentResult {
        require(minimumCoverage in 0f..1f)
        require(dominanceRatio >= 1f)
        require(minimumConfidence in 0f..1f)

        val diagnostics = ArrayList<SpeakerAlignmentDiagnostic>(segments.size)
        val aligned = segments.map { segment ->
            val duration = (segment.endMs - segment.startMs).coerceAtLeast(0L)
            if (duration == 0L) {
                diagnostics += SpeakerAlignmentDiagnostic(segment.startMs, segment.endMs, segment.speakerId, null, 0L, 0L, 0, "zero_duration")
                return@map segment
            }

            val overlapping = turns.mapNotNull { turn ->
                val overlap = minOf(segment.endMs, turn.endMs) - maxOf(segment.startMs, turn.startMs)
                if (overlap <= 0L) null else turn to overlap
            }
            val confident = overlapping.filter { it.first.confidence >= minimumConfidence }
            val overlapBySpeaker = confident
                .groupBy({ it.first.speakerId }, { it.second })
                .mapValues { (_, values) -> values.sum() }
                .entries
                .sortedByDescending { it.value }

            val best = overlapBySpeaker.firstOrNull()
            val second = overlapBySpeaker.getOrNull(1)
            // ASR chunks may include long pauses. Measure speaker dominance against
            // the diarizer-covered speech, not the entire acoustic chunk duration.
            // Keep absolute chunk coverage separately for diagnostics and QA.
            val totalSpeakerOverlapMs = overlapBySpeaker.sumOf { it.value }
            val speechShare = if (totalSpeakerOverlapMs > 0L) {
                (best?.value ?: 0L).toFloat() / totalSpeakerOverlapMs.toFloat()
            } else 0f
            val coverage = (best?.value ?: 0L).toFloat() / duration.toFloat()
            val dominant = second == null || best!!.value.toFloat() >= second.value.toFloat() * dominanceRatio
            val reason = when {
                best == null && overlapping.isEmpty() -> "no_overlap"
                best == null -> "low_confidence_only"
                !dominant -> "ambiguous_speaker_overlap"
                speechShare < minimumCoverage -> "insufficient_coverage"
                else -> "assigned"
            }
            val detected = best?.key.takeIf { reason == "assigned" }
            val finalSpeaker = detected ?: segment.speakerId
            diagnostics += SpeakerAlignmentDiagnostic(
                startMs = segment.startMs,
                endMs = segment.endMs,
                speakerId = finalSpeaker,
                bestSpeakerId = best?.key,
                bestOverlapMs = best?.value ?: 0L,
                secondOverlapMs = second?.value ?: 0L,
                coveragePercent = (coverage * 100f).toInt().coerceIn(0, 100),
                reason = if (detected == null && segment.speakerId != null) "preserved_existing_label_$reason" else reason
            )
            segment.copy(speakerId = finalSpeaker)
        }
        return SpeakerAlignmentResult(aligned, diagnostics)
    }
}

/** A contiguous run of transcript segments assigned to the same speaker. */
data class SpeakerTranscriptRun(
    val startIndex: Int,
    val endExclusive: Int,
    val speakerId: String?
)

/**
 * Groups adjacent ASR segments by speaker identity. ASR chunk boundaries remain
 * invisible when the same speaker continues talking; null labels form contiguous
 * runs that users can correct together in the transcript UI.
 */
fun groupConsecutiveSpeakerSegments(
    segments: List<TranscriptSegment>
): List<SpeakerTranscriptRun> {
    if (segments.isEmpty()) return emptyList()
    val runs = ArrayList<SpeakerTranscriptRun>()
    var runStart = 0
    var speakerId = segments.first().speakerId
    for (index in 1 until segments.size) {
        val nextSpeakerId = segments[index].speakerId
        if (nextSpeakerId != speakerId) {
            runs += SpeakerTranscriptRun(runStart, index, speakerId)
            runStart = index
            speakerId = nextSpeakerId
        }
    }
    runs += SpeakerTranscriptRun(runStart, segments.size, speakerId)
    return runs
}


/**
 * Reassigns individual ASR chunks inside a contiguous speaker run. Text and
 * source-audio timestamps are deliberately preserved; this is a label-only edit.
 */
fun reassignSpeakerSegments(
    segments: List<TranscriptSegment>,
    assignments: Map<Int, String?>
): List<TranscriptSegment> {
    if (assignments.isEmpty()) return segments
    require(assignments.keys.all { it in segments.indices }) {
        "Speaker assignment index is outside the transcript."
    }
    return segments.mapIndexed { index, segment ->
        if (assignments.containsKey(index)) segment.copy(speakerId = assignments[index]) else segment
    }
}
