package com.donglq.meetingnote.asr

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.math.sqrt

/**
 * Pause-aware acoustic chunker. It measures short-frame RMS from the PCM file,
 * joins nearby voiced regions, and places long-recording cuts at local energy
 * minima rather than at fixed clock boundaries. PCM stays on disk; only a small
 * per-frame energy array is retained, so memory is bounded for long recordings.
 *
 * This is an energy-based VAD heuristic, not a neural VAD or a speaker detector.
 */
internal object SpeechSegmenter {
    private const val FRAME_MS = 20
    private const val EDGE_PADDING_MS = 250
    private const val MIN_PAUSE_MS = 300
    private const val MAX_CHUNK_MS = 14_000
    private const val MIN_SPLIT_MS = 5_000

    /** File-backed variant used by production so long PCM is never copied into a FloatArray. */
    fun split(pcmFile: File, sampleRate: Int): List<IntRange> {
        if (!pcmFile.isFile || sampleRate <= 0 || pcmFile.length() < 2L) return emptyList()
        val sampleCount = (pcmFile.length() / 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val frameSize = (sampleRate * FRAME_MS / 1000).coerceAtLeast(1)
        val frameCount = ((sampleCount.toLong() + frameSize - 1L) / frameSize).toInt()
        val rms = DoubleArray(frameCount)
        DataInputStream(BufferedInputStream(FileInputStream(pcmFile))).use { input ->
            for (frame in 0 until frameCount) {
                val count = minOf(frameSize, sampleCount - frame * frameSize)
                var energy = 0.0
                repeat(count) {
                    val value = input.readShort().toDouble() / 32768.0
                    energy += value * value
                }
                rms[frame] = sqrt(energy / count.coerceAtLeast(1))
            }
        }
        return buildRanges(rms, sampleCount, sampleRate)
    }

    /** Array variant retained for deterministic unit tests and small callers. */
    fun split(samples: FloatArray, sampleRate: Int): List<IntRange> {
        if (samples.isEmpty() || sampleRate <= 0) return emptyList()
        val frameSize = (sampleRate * FRAME_MS / 1000).coerceAtLeast(1)
        val frameCount = (samples.size + frameSize - 1) / frameSize
        val rms = DoubleArray(frameCount) { frame ->
            val start = frame * frameSize
            val end = minOf(start + frameSize, samples.size)
            var energy = 0.0
            for (i in start until end) {
                val value = samples[i].toDouble()
                energy += value * value
            }
            sqrt(energy / (end - start).coerceAtLeast(1))
        }
        return buildRanges(rms, samples.size, sampleRate)
    }

    private fun buildRanges(rms: DoubleArray, sampleCount: Int, sampleRate: Int): List<IntRange> {
        if (rms.isEmpty()) return emptyList()
        val sorted = rms.sorted()
        val noiseFloor = sorted[((sorted.size - 1) * 0.20).toInt()]
        val typicalLevel = sorted[((sorted.size - 1) * 0.75).toInt()]
        val silenceThreshold = maxOf(0.0015, noiseFloor * 1.4, typicalLevel * 0.08)
        val minPauseFrames = (MIN_PAUSE_MS / FRAME_MS).coerceAtLeast(1)
        val maxFrames = (MAX_CHUNK_MS / FRAME_MS).coerceAtLeast(1)
        val minFrames = (MIN_SPLIT_MS / FRAME_MS).coerceAtLeast(1)
        val padding = sampleRate * EDGE_PADDING_MS / 1000
        val frameSize = (sampleRate * FRAME_MS / 1000).coerceAtLeast(1)
        val boundaries = ArrayList<Int>()

        // A sustained low-energy pause is a preferred cut even when the recording
        // is shorter than the memory ceiling. Keep the pause itself in the timeline.
        var quietStart = -1
        for (i in 0..rms.size) {
            val quiet = i < rms.size && rms[i] < silenceThreshold
            if (quiet && quietStart < 0) quietStart = i
            if (!quiet && quietStart >= 0) {
                if (i - quietStart >= minPauseFrames) {
                    val midpoint = quietStart + minPauseFrames / 2
                    if (midpoint >= minFrames && midpoint <= rms.size - minFrames) boundaries += midpoint
                }
                quietStart = -1
            }
        }

        val result = ArrayList<IntRange>()
        var cursor = 0
        while (cursor < rms.size) {
            val preferred = boundaries.firstOrNull { it - cursor in minFrames..maxFrames }
            val cut = when {
                preferred != null -> preferred
                rms.size - cursor <= maxFrames -> rms.size
                else -> {
                    val from = cursor + minFrames
                    val until = minOf(rms.size - minFrames, cursor + maxFrames)
                    if (from >= until) minOf(cursor + maxFrames, rms.size)
                    else {
                        var best = from
                        for (i in from + 1 until until) if (rms[i] < rms[best]) best = i
                        best
                    }
                }
            }
            if (cut <= cursor) break
            result += toPaddedRange(cursor, cut, frameSize, padding, sampleCount)
            cursor = cut
        }
        if (cursor < rms.size) result += toPaddedRange(cursor, rms.size, frameSize, padding, sampleCount)
        return result.filter { it.last > it.first }
    }

    private fun toPaddedRange(
        startFrame: Int,
        endFrame: Int,
        frameSize: Int,
        padding: Int,
        sampleCount: Int
    ): IntRange {
        val start = (startFrame * frameSize - padding).coerceAtLeast(0)
        val endExclusive = (endFrame * frameSize + padding).coerceAtMost(sampleCount)
        return start until endExclusive
    }
}
