package com.donglq.meetingnote.asr

import kotlin.math.sqrt

/**
 * Conservative, on-device energy segmenter. It uses adaptive RMS thresholds,
 * hysteresis and pause-aware boundaries; it is intentionally not described as
 * a neural VAD. Original PCM sample offsets are retained for timestamps.
 */
internal object SpeechSegmenter {
    private const val FRAME_MS = 20
    private const val MIN_ACTIVE_MS = 60
    private const val MERGE_GAP_MS = 900
    private const val EDGE_PADDING_MS = 250
    private const val MAX_CHUNK_MS = 14_000
    private const val TARGET_CHUNK_MS = 10_000
    private const val MIN_SPLIT_MS = 5_000
    private const val SPLIT_SEARCH_MS = 2_000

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
                if ((runEnd - runStart) * FRAME_MS >= MIN_ACTIVE_MS) {
                    rawRuns += runStart to runEnd
                }
                runStart = -1
            }
            index++
        }
        if (runStart >= 0 && (frameCount - runStart) * FRAME_MS >= MIN_ACTIVE_MS) {
            rawRuns += runStart to frameCount
        }
        // If the gate cannot confidently distinguish speech from noise, keep
        // the complete audio. Still split long recordings so ASR never receives
        // one unbounded chunk and quiet speech is not silently discarded.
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
        val targetFrames = (TARGET_CHUNK_MS / FRAME_MS).coerceAtLeast(1)
        val minFrames = (MIN_SPLIT_MS / FRAME_MS).coerceAtLeast(1)
        val searchFrames = (SPLIT_SEARCH_MS / FRAME_MS).coerceAtLeast(1)
        val padding = sampleRate * EDGE_PADDING_MS / 1000
        val result = ArrayList<IntRange>()

        for ((regionStart, regionEnd) in merged) {
            var cursor = regionStart
            while (regionEnd - cursor > maxFrames) {
                val target = cursor + targetFrames
                val searchStart = maxOf(cursor + minFrames, target - searchFrames)
                val searchEnd = minOf(regionEnd - minFrames, target + searchFrames)
                var splitAt = target.coerceIn(cursor + 1, regionEnd - 1)
                var lowest = Double.POSITIVE_INFINITY
                if (searchStart < searchEnd) {
                    for (frame in searchStart until searchEnd) {
                        if (rms[frame] < lowest) {
                            lowest = rms[frame]
                            splitAt = frame
                        }
                    }
                }
                result += toPaddedRange(cursor, splitAt, frameSize, padding, samples.size)
                cursor = splitAt
            }
            result += toPaddedRange(cursor, regionEnd, frameSize, padding, samples.size)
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
