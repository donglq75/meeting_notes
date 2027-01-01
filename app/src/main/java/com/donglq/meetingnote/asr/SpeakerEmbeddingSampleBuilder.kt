package com.donglq.meetingnote.asr

/**
 * Builds one identity sample for a window-local speaker.
 *
 * Prefer one clean, continuous utterance. If the diarizer split a person's speech
 * into several short turns, concatenate a small set of that speaker's own turns
 * with silence between them so the embedding model still receives enough speech.
 */
internal object SpeakerEmbeddingSampleBuilder {
    private const val SAMPLE_RATE = 16_000
    private const val MIN_CONTINUOUS_SPEECH_SAMPLES = 2_500L * SAMPLE_RATE / 1_000L
    private const val MIN_FRAGMENT_SAMPLES = 500L * SAMPLE_RATE / 1_000L
    private const val MAX_CONTINUOUS_SAMPLES = 14_000L * SAMPLE_RATE / 1_000L
    private const val MAX_COMBINED_SPEECH_SAMPLES = 8_000L * SAMPLE_RATE / 1_000L
    private const val MAX_FRAGMENT_COUNT = 8
    private const val SILENCE_SAMPLES = SAMPLE_RATE / 8

    fun build(
        audio: FloatArray,
        rangesSeconds: List<Pair<Float, Float>>,
        sampleRate: Int = SAMPLE_RATE
    ): FloatArray? {
        if (audio.isEmpty() || sampleRate != SAMPLE_RATE || rangesSeconds.isEmpty()) return null

        val ranges = rangesSeconds.mapNotNull { (rawStart, rawEnd) ->
            if (!rawStart.isFinite() || !rawEnd.isFinite() || rawEnd <= rawStart) return@mapNotNull null
            val start = (rawStart * sampleRate).toInt().coerceIn(0, audio.size)
            val end = (rawEnd * sampleRate).toInt().coerceIn(start, audio.size)
            if (end <= start) null else start until end
        }
        if (ranges.isEmpty()) return null

        // Preserve the established single-utterance path whenever a sufficiently
        // long turn exists. It avoids adding artificial boundaries to clean speech.
        val continuous = ranges
            .filter {
                val length = it.last - it.first + 1L
                length in MIN_CONTINUOUS_SPEECH_SAMPLES..MAX_CONTINUOUS_SAMPLES
            }
            .maxByOrNull { it.last - it.first }
        if (continuous != null) return audio.copyOfRange(continuous.first, continuous.last + 1)

        // A collection of short turns can still represent a reliable voice sample.
        // Choose the clearest (longest) fragments first, then restore chronological
        // order before concatenation. Never exceed the embedding input budget.
        val fragments = ranges
            .filter {
                val length = it.last - it.first + 1L
                length in MIN_FRAGMENT_SAMPLES until MIN_CONTINUOUS_SPEECH_SAMPLES
            }
            .sortedByDescending { it.last - it.first }
        val selected = mutableListOf<IntRange>()
        var speechSamples = 0L
        for (fragment in fragments) {
            val length = fragment.last - fragment.first + 1L
            if (selected.size >= MAX_FRAGMENT_COUNT) break
            if (speechSamples + length > MAX_COMBINED_SPEECH_SAMPLES) continue
            if (selected.any { fragment.first <= it.last && it.first <= fragment.last }) continue
            selected += fragment
            speechSamples += length
            if (speechSamples >= MIN_CONTINUOUS_SPEECH_SAMPLES) break
        }
        if (speechSamples < MIN_CONTINUOUS_SPEECH_SAMPLES || selected.size < 2) return null

        val ordered = selected.sortedBy { it.first }
        // Do not double-count overlapping detections from the same local speaker.
        val nonOverlapping = mutableListOf<IntRange>()
        var previousEnd = -1
        for (range in ordered) {
            if (range.first < previousEnd) continue
            nonOverlapping += range
            previousEnd = range.last + 1
        }
        val finalSpeechSamples = nonOverlapping.sumOf { it.last - it.first + 1L }
        if (finalSpeechSamples < MIN_CONTINUOUS_SPEECH_SAMPLES) return null

        val outputSize = finalSpeechSamples + SILENCE_SAMPLES.toLong() * (nonOverlapping.size - 1)
        if (outputSize > Int.MAX_VALUE) return null
        val output = FloatArray(outputSize.toInt())
        var destination = 0
        nonOverlapping.forEachIndexed { index, range ->
            val length = range.last - range.first + 1
            audio.copyInto(output, destination, range.first, range.last + 1)
            destination += length
            if (index != nonOverlapping.lastIndex) destination += SILENCE_SAMPLES
        }
        return output
    }
}
