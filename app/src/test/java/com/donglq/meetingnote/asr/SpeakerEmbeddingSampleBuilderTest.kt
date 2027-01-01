package com.donglq.meetingnote.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerEmbeddingSampleBuilderTest {
    private val sampleRate = 16_000

    @Test
    fun keepsOneClearContinuousUtteranceUnchanged() {
        val audio = FloatArray(sampleRate * 6) { (it % 101) / 101f }
        val sample = SpeakerEmbeddingSampleBuilder.build(
            audio,
            listOf(0.2f to 1.2f, 2.0f to 5.5f)
        )

        assertEquals(sampleRate * 3 + sampleRate / 2, sample!!.size)
        assertEquals(audio[(2.0f * sampleRate).toInt()], sample[0])
    }

    @Test
    fun combinesSeveralShortTurnsToReachEmbeddingMinimum() {
        val audio = FloatArray(sampleRate * 10) { (it % 97) / 97f }
        val sample = SpeakerEmbeddingSampleBuilder.build(
            audio,
            listOf(0.2f to 1.2f, 2.0f to 3.1f, 4.0f to 5.2f)
        )

        assertTrue(sample != null)
        // 3.3 seconds of speech plus two 125 ms separators.
        assertEquals(sampleRate * 3 + sampleRate * 55 / 100, sample!!.size)
    }

    @Test
    fun rejectsInsufficientOrSingleVeryShortSpeech() {
        val audio = FloatArray(sampleRate * 4)
        assertNull(SpeakerEmbeddingSampleBuilder.build(audio, listOf(0.1f to 1.1f, 2.0f to 2.8f)))
        assertNull(SpeakerEmbeddingSampleBuilder.build(audio, listOf(0.1f to 1.4f)))
    }

    @Test
    fun ignoresOverlappingFragmentsInsteadOfDuplicatingAudio() {
        val audio = FloatArray(sampleRate * 8) { it.toFloat() }
        val sample = SpeakerEmbeddingSampleBuilder.build(
            audio,
            listOf(0.0f to 1.8f, 1.0f to 2.8f, 3.5f to 4.7f)
        )

        // The overlapping 1.8-second fragment is skipped; the independent
        // 1.2-second turn is retained, producing 3 seconds of speech total.
        assertTrue(sample != null)
        assertEquals(sampleRate * 3 + sampleRate / 8, sample!!.size)
        assertEquals(audio[(3.5f * sampleRate).toInt()], sample[sampleRate * 2 - sampleRate / 5])
    }
}
