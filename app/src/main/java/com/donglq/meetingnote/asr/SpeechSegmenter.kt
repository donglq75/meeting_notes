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
    private const val MIN_ACTIVE_MS = 60
    private const val MERGE_GAP_MS = 900
    private const val EDGE_PADDING_MS = 250
    private const val MAX_CHUNK_MS = 14_000
    private const val MIN_SPLIT_MS = 5_000
    private const val SPLIT_SEARCH_MS = 2_000

    /** File-backed variant used by production so long PCM is never copied into a FloatArray. */
    fun split(pcmFile: File, sampleRate: Int): List<IntRange> {
        if (!pcmFile.isFile || sampleRate <= 0L || pcmFile.length() < 2L) return emptyList()
        val sampleCount = (pcmFile.length() / 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val frameSize = (sampleRate * FRAME_MS / 1000).coerceAtLeast(1)
        val frameCount = (sampleCount + frameSize - 1) / frameSize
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
        val sorted = rms.sorted()
        val noiseFloor = sorted[((sorted.size - 1) * 0.20).toInt()]
        val speechLevel = sorted[((sorted.size - 1) * 0.75).toInt()]
        // Avoid a single loud transient setting the threshold for the whole file.
        val startThreshold = maxOf(0.0015, noiseFloor * 1.4, speechLevel * 0.08)
        val stopThreshold = startThreshold * 0.62

        val rawRuns = ArrayList<Pair<Int, Int>>()
        var runStart = -1
        var index = 0
        while (index < frameCount) {
            if (runStart < 0) {
                if (rms[index] >= startThreshold) runStart = index
            } else if (rms[index] < stopThreshold) {
                val runEnd = index
                if ((runEnd - runStart) * FRAME_MS >= MIN_ACTIVE_MS) rawRuns += runStart to runEnd
                runStart = -1
            }
            index++
        }
        if (runStart >= 0 && (frameCount - runStart) * FRAME_MS >= MIN_ACTIVE_MS) {
            rawRuns += runStart to frameCount
        }

        // If the gate cannot confidently distinguish speech from noise, retain all audio.
        val merged = ArrayList<Pair<Int, Int>>()
        if (rawRuns.isEmpty()) {
            merged += 0 to frameCount
        } else {
            var current = rawRuns.first()
            for (next in rawRuns.drop(1)) {
                if ((next.first - current.second) * FRAME_MS <= MERGE_GAP_MS) {
                    current = current.first to next.second
                } else {
                    merged += current
                    current = next
                }
            }
            merged += current
        }

        val maxFrames = (MAX_CHUNK_MS / FRAME_MS).coerceAtLeast(1)
        val minFrames = (MIN_SPLIT_MS / FRAME_MS).coerceAtLeast(1)
        val searchFrames = (SPLIT_SEARCH_MS / FRAME_MS).coerceAtLeast(1)
        val padding = sampleRate * EDGE_PADDING_MS / 1000
        val frameSize = (sampleRate * FRAME_MS / 1000).coerceAtLeast(1)
        val result = ArrayList<IntRange>()

        for ((regionStart, regionEnd) in merged) {
            var cursor = regionStart
            while (regionEnd - cursor > maxFrames) {
                // Search the whole safe interval (5–14 s) for the quietest acoustic
                // boundary. The midpoint is only a tie-breaker for steady-level audio.
                val target = cursor + (minFrames + maxFrames) / 2
                val searchStart = cursor + minFrames
                val searchEnd = minOf(regionEnd - minFrames, cursor + maxFrames)
                var splitAt = target.coerceIn(cursor + 1, regionEnd - 1)
                var lowest = Double.POSITIVE_INFINITY
                if (searchStart < searchEnd) {
                    for (frame in searchStart until searchEnd) {
                        if (rms[frame] < lowest ||
                            (rms[frame] == lowest && kotlin.math.abs(frame - target) < kotlin.math.abs(splitAt - target))
                        ) {
                            lowest = rms[frame]
                            splitAt = frame
                        }
                    }
                }
                result += toPaddedRange(cursor, splitAt, frameSize, padding, sampleCount)
                cursor = splitAt
            }
            result += toPaddedRange(cursor, regionEnd, frameSize, padding, sampleCount)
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
