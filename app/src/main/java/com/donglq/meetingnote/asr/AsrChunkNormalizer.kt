package com.donglq.meetingnote.asr

import com.donglq.meetingnote.core.asr.TranscriptSegment
import java.util.Locale

/**
 * Normalizes ASR text with short cross-chunk context while retaining source audio
 * boundaries and immutable raw recognizer text.
 *
 * When normalization changes a phrase across a chunk boundary, only the smallest
 * matching window (up to three adjacent chunks) is combined into one segment.
 * This avoids pretending that the normalized phrase belongs to just one chunk.
 */
internal object AsrChunkNormalizer {
    fun normalize(chunks: List<TranscriptSegment>): List<TranscriptSegment> {
        if (chunks.isEmpty()) return emptyList()
        val output = ArrayList<TranscriptSegment>()
        var index = 0

        while (index < chunks.size) {
            val current = chunks[index]
            // Use the overlap-deduplicated recognition text for normalization; rawText
            // remains the untouched recognizer output for diagnostics/review.
            val currentRaw = current.text.takeIf { it.isNotBlank() }
            if (currentRaw == null) {
                output += current
                index++
                continue
            }

            var mergeEnd = index
            val maxEnd = minOf(chunks.lastIndex, index + MAX_CONTEXT_CHUNKS - 1)
            for (candidateEnd in (index + 1)..maxEnd) {
                val window = chunks.subList(index, candidateEnd + 1)
                if (window.any { it.text.isBlank() }) break

                val joinedText = window.joinToString(" ") { it.text.trim() }
                val normalizedJoined = TranscriptTextFormatter.format(joinedText)
                val normalizedSeparately = window.joinToString(" ") {
                    TranscriptTextFormatter.format(it.text.trim())
                }
                if (comparisonText(normalizedJoined) != comparisonText(normalizedSeparately)) {
                    mergeEnd = candidateEnd
                    break
                }
            }

            if (mergeEnd > index) {
                val window = chunks.subList(index, mergeEnd + 1)
                val joinedText = window.joinToString(" ") { it.text.trim() }
                val originalRaw = window.joinToString(" ") { (it.rawText ?: it.text).trim() }
                output += TranscriptSegment(
                    startMs = window.first().startMs,
                    endMs = window.last().endMs,
                    text = TranscriptTextFormatter.format(joinedText),
                    rawText = originalRaw
                )
                index = mergeEnd + 1
            } else {
                output += current.copy(text = TranscriptTextFormatter.format(currentRaw))
                index++
            }
        }
        return output
    }

    private fun comparisonText(value: String): String =
        value.lowercase(Locale("vi", "VN")).replace(Regex("\\s+"), " ").trim()

    private const val MAX_CONTEXT_CHUNKS = 3
}
