package com.donglq.meetingnote

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration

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

internal fun resolveAudioExcerptRanges(
    notes: String,
    transcript: String,
    highlights: List<TranscriptHighlight>,
    segments: List<TranscriptSegment>
): List<AudioExcerptRange> {
    if (notes.isBlank() || transcript.isBlank() || highlights.isEmpty() || segments.isEmpty()) return emptyList()
    data class TimedText(val start: Int, val end: Int, val startMs: Long, val endMs: Long)
    var cursor = 0
    val timedSegments = segments.mapNotNull { segment ->
        val value = segment.text.trim()
        if (value.isEmpty()) return@mapNotNull null
        val start = cursor
        val end = start + value.length
        cursor = end + 1
        TimedText(start, end, segment.startMs, segment.endMs)
    }
    val selected = notes.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.flatMap { note ->
        highlights.asSequence().filter { range ->
            range.start >= 0 && range.end <= transcript.length && transcript.substring(range.start, range.end).trim() == note
        }
    }.mapNotNull { highlight ->
        val touched = timedSegments.filter { it.end > highlight.start && it.start < highlight.end }
        if (touched.isEmpty()) null else AudioExcerptRange(
            (touched.first().startMs - 300L).coerceAtLeast(0L),
            touched.last().endMs + 300L
        )
    }.sortedBy { it.startMs }.toList()
    if (selected.isEmpty()) return emptyList()
    val merged = mutableListOf<AudioExcerptRange>()
    selected.forEach { item ->
        val last = merged.lastOrNull()
        if (last != null && item.startMs <= last.endMs + 150L) {
            merged[merged.lastIndex] = AudioExcerptRange(last.startMs, maxOf(last.endMs, item.endMs))
        } else merged += item
    }
    return merged
}

internal fun buildTranscriptAnnotatedString(text: String, highlights: List<TranscriptHighlight>): AnnotatedString = buildAnnotatedString {
    append(text)
    highlights.forEach { item ->
        val start = item.start.coerceIn(0, text.length)
        val end = item.end.coerceIn(start, text.length)
        if (end > start) {
            if (item.colorHex == "__STRIKE__") {
                addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, end)
            } else {
                runCatching { addStyle(SpanStyle(background = Color(android.graphics.Color.parseColor(item.colorHex))), start, end) }
            }
        }
    }}
