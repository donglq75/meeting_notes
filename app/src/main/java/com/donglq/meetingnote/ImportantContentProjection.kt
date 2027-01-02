package com.donglq.meetingnote

/**
 * Rebuilds NDQT from the surviving non-strike transcript ranges.
 *
 * This is a projection of markup state, not an independent source of truth:
 * invalid/stale ranges are ignored and the remaining source text is emitted
 * in transcript order, preserving duplicate highlights.
 */
internal fun buildImportantContentFromHighlights(
    highlights: List<TranscriptHighlight>,
    transcriptText: String
): String {
    val whitespace = Regex("\\s+")
    return highlights.asSequence()
        .filter {
            it.colorHex != "__STRIKE__" &&
                it.start >= 0 &&
                it.end <= transcriptText.length &&
                it.end > it.start
        }
        .sortedWith(compareBy<TranscriptHighlight> { it.start }.thenBy { it.end })
        .map { transcriptText.substring(it.start, it.end).trim().replace(whitespace, " ") }
        .filter { it.isNotBlank() }
        .joinToString("\n")
}
