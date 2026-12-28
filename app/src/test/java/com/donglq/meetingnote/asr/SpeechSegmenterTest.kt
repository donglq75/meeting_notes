package com.donglq.meetingnote.asr

import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSegmenterTest {
    private val sampleRate = 16_000

    @Test fun emptyInputProducesNoRegions() {
        assertTrue(SpeechSegmenter.split(floatArrayOf(), sampleRate).isEmpty())
    }

    @Test fun quietInputFallsBackToWholeAudioToProtectQuietSpeech() {
        val samples = FloatArray(sampleRate * 2) { 0.0001f }
        assertEquals(listOf(0 until samples.size), SpeechSegmenter.split(samples, sampleRate))
    }

    @Test fun longSilenceSeparatesSpeechRegions() {
        val samples = FloatArray(sampleRate * 18)
        fillTone(samples, 0, sampleRate * 6, 0.08f)
        fillTone(samples, sampleRate * 12, sampleRate * 18, 0.08f)
        val regions = SpeechSegmenter.split(samples, sampleRate)
        assertEquals(2, regions.size)
        // The two windows overlap slightly to retain phonetic context at the cut.
        assertTrue(regions[0].last >= regions[1].first)
        assertTrue(regions[0].last < sampleRate * 7)
    }

    @Test fun longContinuousSpeechIsSplitBelowMaximumChunkLength() {
        val samples = FloatArray(sampleRate * 32) { index ->
            if ((index / 80) % 2 == 0) 0.08f else -0.08f
        }
        val regions = SpeechSegmenter.split(samples, sampleRate)
        assertTrue(regions.size >= 2)
        assertTrue(regions.all { it.last - it.first + 1 <= sampleRate * 14 + sampleRate / 2 })
    }


    @Test fun fileBackedSegmentationMatchesArraySegmentationWithoutLoadingWholePcm() {
        val samples = FloatArray(sampleRate * 18)
        fillTone(samples, 0, sampleRate * 6, 0.08f)
        fillTone(samples, sampleRate * 12, sampleRate * 18, 0.08f)
        val file = File.createTempFile("mnote-vad-test-", ".pcm")
        try {
            DataOutputStream(FileOutputStream(file)).use { output ->
                samples.forEach { output.writeShort((it * 32767f).toInt()) }
            }
            assertEquals(SpeechSegmenter.split(samples, sampleRate), SpeechSegmenter.split(file, sampleRate))
        } finally {
            file.delete()
        }
    }

    private fun fillTone(samples: FloatArray, start: Int, end: Int, amplitude: Float) {
        for (i in start until end) samples[i] = if ((i / 80) % 2 == 0) amplitude else -amplitude
    }
}
