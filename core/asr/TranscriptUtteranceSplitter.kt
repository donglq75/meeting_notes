package com.donglq.meetingnote.core.asr

/**
 * Splits one recognized text segment into user-confirmed utterances.
 *
 * The source segment's audio interval is intentionally retained for every
 * utterance. This permits interleaved/overlapping speakers without inventing
 * word timestamps or pretending that the engine found precise boundaries.
 * Embeddings/raw recognizer text are cleared because they cannot safely be
 * attributed to individual fragments.
 */
fun splitTranscriptSegmentIntoUtterances(
    source: TranscriptSegment,
    utterances: List<String>,
    speakerIds: List<String?>
): List<TranscriptSegment> {
    require(utterances.size >= 2) { "At least two utterances are required." }
    require(utterances.size == speakerIds.size) { "Each utterance needs one speaker assignment." }
    val cleaned = utterances.map(String::trim)
    require(cleaned.all(String::isNotBlank)) { "Utterances cannot be blank." }
    return cleaned.mapIndexed { index, text ->
        source.copy(
            text = text,
            speakerId = speakerIds[index],
            rawText = null,
            speakerEmbedding = null
        )
    }
}
