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
        val frameCount = rms.size
        val maxFrames = (MAX_CHUNK_MS / FRAME_MS).coerceAtLeast(1)
        val minFrames = (MIN_SPLIT_MS / FRAME_MS).coerceAtLeast(1)
        val padding = sampleRate * EDGE_PADDING_MS / 1000
        val frameSize = (sampleRate * FRAME_MS / 1000).coerceAtLeast(1)
        val result = ArrayList<IntRange>()

        // Preserve the complete source timeline, including low-volume speech and silence.
        // Long recordings are cut only when necessary, at the quietest point in a safe
        // 5–14 second interval. Thus duration is a memory ceiling, never a sentence boundary.
        var cursor = 0
        while (frameCount - cursor > maxFrames) {
            val searchStart = cursor + minFrames
            val searchEnd = minOf(frameCount - minFrames, cursor + maxFrames)
            if (searchStart >= searchEnd) break
            val midpoint = (searchStart + searchEnd) / 2
            var splitAt = midpoint
            var lowest = Double.POSITIVE_INFINITY
            for (frame in searchStart until searchEnd) {
                if (rms[frame] < lowest ||
                    (rms[frame] == lowest && kotlin.math.abs(frame - midpoint) < kotlin.math.abs(splitAt - midpoint))
                ) {
                    lowest = rms[frame]
                    splitAt = frame
                }
            }
            result += toPaddedRange(cursor, splitAt, frameSize, padding, sampleCount)
            cursor = splitAt
        }
        if (cursor < frameCount) {
            result += toPaddedRange(cursor, frameCount, frameSize, padding, sampleCount)
        }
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
