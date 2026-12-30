package com.donglq.meetingnote

import com.donglq.meetingnote.core.asr.TranscriptSegment
import com.donglq.meetingnote.core.asr.groupConsecutiveSpeakerSegments

internal fun formatTranscriptSegments(segments: List<TranscriptSegment>): String =
    segments.asSequence().map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

internal fun speakerDisplayLabel(speakerId: String?, speakerIds: List<String>): String {
    if (speakerId == null) return "Chưa xác định"
    val index = speakerIds.indexOf(speakerId)
    return if (index >= 0) "Người nói ${index + 1}" else "Người nói"
}

internal fun formatSpeakerLabeledTranscript(
    segments: List<TranscriptSegment>,
    speakerIds: List<String>
): String = groupConsecutiveSpeakerSegments(segments).joinToString("\n\n") { run ->
    val label = speakerDisplayLabel(run.speakerId, speakerIds) + ":"
    val text = segments.subList(run.startIndex, run.endExclusive)
        .joinToString(" ") { it.text.trim() }
    "$label\n$text"
}
