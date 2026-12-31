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

internal fun formatFileSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1) "%.1f MB".format(mb) else "%.0f KB".format(bytes / 1024.0)
}

internal fun formatTimestamp(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

internal fun formatDuration(milliseconds: Long): String {
    return if (milliseconds >= 60_000L) {
        "%.1f phút".format(milliseconds / 60_000.0)
    } else {
        "%.1f giây".format(milliseconds / 1000.0)
    }
}
