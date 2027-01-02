package com.donglq.meetingnote

/**
 * Pre-indexes valid transcript annotations by their trimmed source text.
 *
 * Exact and whitespace-normalized lookups retain source order, matching the
 * previous filter/getOrNull behavior while avoiding a full highlight scan per
 * NDQT row.
 */
internal class ImportantContentHighlightIndex(
    highlights: List<TranscriptHighlight>,
    transcriptText: String
) {
    private val exactMatches = LinkedHashMap<String, MutableList<TranscriptHighlight>>()
    private val normalizedMatches = LinkedHashMap<String, MutableList<TranscriptHighlight>>()

    init {
        highlights.forEach { highlight ->
            if (highlight.colorHex == "__STRIKE__" ||
                highlight.start < 0 ||
                highlight.end < highlight.start ||
                highlight.end > transcriptText.length
            ) return@forEach

            val sourceText = transcriptText.substring(highlight.start, highlight.end).trim()
            exactMatches.getOrPut(sourceText) { mutableListOf() }.add(highlight)
            val normalized = sourceText.replace(Regex("\\s+"), " ")
            normalizedMatches.getOrPut(normalized) { mutableListOf() }.add(highlight)
        }
    }

    fun find(item: String, occurrence: Int, normalizeWhitespace: Boolean): TranscriptHighlight? {
        if (occurrence < 0) return null
        val matches = if (normalizeWhitespace) normalizedMatches[item] else exactMatches[item]
        return matches?.getOrNull(occurrence)
    }
}
