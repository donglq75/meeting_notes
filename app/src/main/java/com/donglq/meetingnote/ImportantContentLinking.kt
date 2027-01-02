package com.donglq.meetingnote

/**
 * Finds the transcript annotation linked to the Nth occurrence of an important-content item.
 *
 * The two callers intentionally use different text matching rules to preserve their
 * existing behavior: the panel tint collapses whitespace, while source navigation
 * historically requires an exact trimmed match.
 */
internal fun findImportantContentHighlight(
    highlights: List<TranscriptHighlight>,
    transcriptText: String,
    item: String,
    occurrence: Int,
    normalizeWhitespace: Boolean
): TranscriptHighlight? {
    if (occurrence < 0) return null
    val matching = highlights.filter { highlight ->
        if (highlight.colorHex == "__STRIKE__" ||
            highlight.start < 0 ||
            highlight.end < highlight.start ||
            highlight.end > transcriptText.length
        ) {
            false
        } else {
            val sourceText = transcriptText.substring(highlight.start, highlight.end).trim()
            if (normalizeWhitespace) {
                sourceText.replace(Regex("\\s+"), " ") == item
            } else {
                sourceText == item
            }
        }
    }
    return matching.getOrNull(occurrence)
}
