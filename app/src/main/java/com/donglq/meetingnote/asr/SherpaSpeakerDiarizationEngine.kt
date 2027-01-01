package com.donglq.meetingnote.asr

import android.content.Context
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.donglq.meetingnote.core.asr.TranscriptSegment
import com.donglq.meetingnote.core.asr.SpeakerDiarizationEngine
import com.donglq.meetingnote.core.asr.SpeakerTurn
import com.donglq.meetingnote.ActivityLog
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.json.JSONObject

/**
 * Sherpa-ONNX offline diarization. Model files are downloaded once to app-private
 * storage and SHA-256 verified before native inference. Audio never leaves the device.
 */
internal class SherpaSpeakerDiarizationEngine(
    context: Context
) : SpeakerDiarizationEngine {
    private val appContext = context.applicationContext
    private val mutex = Mutex()

    override val engineId = "sherpa-pyannote-3dspeaker"
    override val engineVersion = "pyannote-segmentation-3.0-int8 / 3D-Speaker ERes2Net / sherpa-onnx-2.0.4"

    override suspend fun diarize(
        pcm16kMono: File,
        onProgress: (Float) -> Unit
    ): List<SpeakerTurn> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val operationId = ActivityLog.newOperationId()
            val startedAt = System.nanoTime()
            require(pcm16kMono.isFile && pcm16kMono.length() >= 2L) {
                "Không có PCM hợp lệ để phân biệt người nói."
            }
            val sampleCount = pcm16kMono.length() / 2L
            val durationMs = sampleCount * 1000L / SAMPLE_RATE
            val windowCount = ((sampleCount + WINDOW_STEP_SAMPLES - 1L) / WINDOW_STEP_SAMPLES).toInt()

            ActivityLog.record(
                appContext, "ASR_DIARIZATION", "started", operationId = operationId,
                details = mapOf(
                    "sampleCount" to sampleCount,
                    "durationMs" to durationMs,
                    "pcmBytes" to pcm16kMono.length(),
                    "processingMode" to "overlapping_windows",
                    "windowCount" to windowCount,
                    "windowSeconds" to WINDOW_SAMPLES / SAMPLE_RATE
                )
            )
            val models = SpeakerDiarizationModelStore.ensureInstalled(appContext, onProgress)
            ActivityLog.record(
                appContext, "ASR_DIARIZATION", "models_ready", operationId = operationId,
                details = mapOf("modelDirectory" to models.name)
            )

            val config = OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                        model = File(models, "segmentation.int8.onnx").absolutePath,
                        // Pyannote uses 10-second model windows. A 0.18 shift ratio
                        // advances by 1.8 seconds, reducing repeated ONNX inference by
                        // about 17% versus 0.15 while retaining 8.2 seconds of overlap.
                        windowShiftRatio = PYANNOTE_WINDOW_SHIFT_RATIO
                    ),
                    numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)),
                    provider = "cpu"
                ),
                embedding = SpeakerEmbeddingExtractorConfig(
                    model = File(models, "speaker-embedding.onnx").absolutePath,
                    numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)),
                    provider = "cpu"
                ),
                clustering = FastClusteringConfig(
                    numClusters = -1,
                    threshold = 0.5f,
                    computeConfidence = true
                ),
                minDurationOn = 0.2f,
                minDurationOff = 0.5f
            )
            val embeddingConfig = SpeakerEmbeddingExtractorConfig(
                model = File(models, "speaker-embedding.onnx").absolutePath,
                numThreads = minOf(2, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)),
                provider = "cpu"
            )

            val diarizer = OfflineSpeakerDiarization(config = config)
            val embeddingExtractor = SpeakerEmbeddingExtractor(config = embeddingConfig)
            val reconciler = LongMeetingSpeakerReconciler()
            val output = ArrayList<SpeakerTurn>()
            val checkpointDirectory = File(appContext.filesDir, "asr-checkpoints").apply { mkdirs() }
            val pcmFingerprint = sha256(pcm16kMono)
            val checkpointFile = File(checkpointDirectory, "diarization-$pcmFingerprint.json")
            var firstWindowIndex = 0
            runCatching {
                if (checkpointFile.isFile) {
                    val saved = JSONObject(checkpointFile.readText())
                    require(saved.optInt("version", -1) == CHECKPOINT_VERSION)
                    require(saved.optLong("pcmBytes", -1L) == pcm16kMono.length())
                    require(saved.optInt("windowCount", -1) == windowCount)
                    val next = saved.optInt("nextWindowIndex", -1)
                    require(next in 0..windowCount)
                    val savedTurns = saved.optJSONArray("turns") ?: error("Missing checkpoint turns")
                    for (index in 0 until savedTurns.length()) {
                        val item = savedTurns.optJSONObject(index) ?: continue
                        val startMs = item.optLong("startMs", -1L)
                        val endMs = item.optLong("endMs", -1L)
                        val speakerId = item.optString("speakerId")
                        val confidence = item.optDouble("confidence", 0.0).toFloat()
                        if (startMs >= 0L && endMs > startMs && speakerId.isNotBlank() && confidence in 0f..1f) {
                            output += SpeakerTurn(startMs, endMs, speakerId, confidence)
                        }
                    }
                    reconciler.restoreState(saved.getJSONObject("reconciler"))
                    firstWindowIndex = next
                    ActivityLog.record(
                        appContext, "ASR_DIARIZATION", "checkpoint_restored", operationId = operationId,
                        details = mapOf("nextWindowIndex" to firstWindowIndex, "windowCount" to windowCount,
                            "restoredTurnCount" to output.size)
                    )
                }
            }.onFailure { error ->
                output.clear()
                firstWindowIndex = 0
                checkpointFile.delete()
                ActivityLog.record(
                    appContext, "ASR_DIARIZATION", "checkpoint_discarded", "WARN", operationId,
                    details = mapOf("reason" to (error.localizedMessage ?: error.javaClass.simpleName))
                )
            }
            try {
                require(diarizer.sampleRate() == SAMPLE_RATE) {
                    "Mô hình phân biệt người nói yêu cầu âm thanh 16 kHz."
                }
                // Reuse the large JNI input buffer across 5-minute windows. Allocating a
                // fresh ~19 MB FloatArray for every window creates avoidable GC pressure
                // during long recordings. A shorter final window gets its own exact-size
                // array so stale samples from the previous window are never processed.
                val reusableWindowBuffer = FloatArray(minOf(WINDOW_SAMPLES, sampleCount).toInt())
                // Read PCM in bounded byte blocks instead of invoking readShort() for
                // every sample. Keep the existing big-endian interpretation unchanged.
                val pcmReadBuffer = ByteArray(128 * 1024)
                val pcm = java.io.RandomAccessFile(pcm16kMono, "r")
                try {
                    var windowIndex = firstWindowIndex
                    var windowStartSample = firstWindowIndex.toLong() * WINDOW_STEP_SAMPLES
                    while (windowStartSample < sampleCount) {
                        val windowEndSample = minOf(sampleCount, windowStartSample + WINDOW_SAMPLES)
                        val windowSampleCount = (windowEndSample - windowStartSample).toInt()
                        val windowArrayBytes = windowSampleCount.toLong() * Float.SIZE_BYTES
                        val runtime = Runtime.getRuntime()
                        fun availableHeapBytes(): Long =
                            runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
                        var freeHeapBytes = availableHeapBytes()
                        if (freeHeapBytes < windowArrayBytes + MIN_FREE_HEAP_RESERVE_BYTES) {
                            // Earlier versions reserved 160 MB even though each 5-minute
                            // window needs only ~19 MB. This could abort long recordings
                            // after a few windows as temporary arrays accumulated.
                            System.gc()
                            freeHeapBytes = availableHeapBytes()
                            ActivityLog.record(
                                appContext, "ASR_DIARIZATION", "window_memory_gc",
                                operationId = operationId,
                                details = mapOf(
                                    "windowIndex" to windowIndex,
                                    "freeHeapBytes" to freeHeapBytes,
                                    "windowArrayBytes" to windowArrayBytes,
                                    "reserveBytes" to MIN_FREE_HEAP_RESERVE_BYTES
                                )
                            )
                        }
                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "window_memory_check",
                            operationId = operationId,
                            details = mapOf(
                                "windowIndex" to windowIndex,
                                "windowCount" to windowCount,
                                "freeHeapBytes" to freeHeapBytes,
                                "windowArrayBytes" to windowArrayBytes,
                                "reserveBytes" to MIN_FREE_HEAP_RESERVE_BYTES
                            )
                        )
                        if (freeHeapBytes < windowArrayBytes + MIN_FREE_HEAP_RESERVE_BYTES) {
                            throw IllegalStateException(
                                "Không đủ RAM heap để xử lý cửa sổ phân biệt người nói (free=" + freeHeapBytes +
                                    ", needed=" + (windowArrayBytes + MIN_FREE_HEAP_RESERVE_BYTES) +
                                    "). Transcript ASR vẫn được giữ nguyên."
                            )
                        }

                        val windowReadStartedAt = System.nanoTime()
                        val samples = try {
                            if (windowSampleCount == reusableWindowBuffer.size) {
                                reusableWindowBuffer
                            } else {
                                reusableWindowBuffer.copyOf(windowSampleCount)
                            }
                        } catch (error: OutOfMemoryError) {
                            throw IllegalStateException(
                                "Không đủ RAM để chuẩn bị một đoạn âm thanh cho phân biệt người nói. Transcript ASR vẫn được giữ nguyên.",
                                error
                            )
                        }
                        pcm.seek(windowStartSample * 2L)
                        var sampleIndex = 0
                        var remainingBytes = windowSampleCount * Short.SIZE_BYTES
                        while (remainingBytes > 0) {
                            val bytesToRead = minOf(remainingBytes, pcmReadBuffer.size)
                            pcm.readFully(pcmReadBuffer, 0, bytesToRead)
                            var byteIndex = 0
                            val samplesInBlock = bytesToRead / Short.SIZE_BYTES
                            repeat(samplesInBlock) {
                                val value = (pcmReadBuffer[byteIndex].toInt() shl 8) or
                                    (pcmReadBuffer[byteIndex + 1].toInt() and 0xff)
                                samples[sampleIndex++] = value.toFloat() / 32768f
                                byteIndex += Short.SIZE_BYTES
                            }
                            remainingBytes -= bytesToRead
                        }

                        val windowReadDurationMs = (System.nanoTime() - windowReadStartedAt) / 1_000_000L
                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "window_started",
                            operationId = operationId,
                            details = mapOf(
                                "windowIndex" to windowIndex,
                                "windowCount" to windowCount,
                                "windowStartMs" to (windowStartSample * 1000L / SAMPLE_RATE),
                                "windowEndMs" to (windowEndSample * 1000L / SAMPLE_RATE),
                                "windowReadDurationMs" to windowReadDurationMs,
                                "freeHeapBytes" to availableHeapBytes()
                            )
                        )
                        reconciler.beginWindow()
                        val nativeStartedAt = System.nanoTime()
                        val nativeSegments = try {
                            diarizer.process(samples)
                        } catch (error: OutOfMemoryError) {
                            ActivityLog.record(
                                appContext, "ASR_DIARIZATION", "window_native_oom", "ERROR",
                                operationId,
                                details = mapOf("windowIndex" to windowIndex),
                                error = error
                            )
                            throw IllegalStateException(
                                "Bộ phân biệt người nói hết bộ nhớ khi xử lý một cửa sổ âm thanh. Transcript ASR vẫn được giữ nguyên.",
                                error
                            )
                        }

                        // Group once so selecting one representative utterance per speaker
                        // is O(turns), rather than rescanning and sorting every turn once per speaker.
                        val segmentsBySpeaker = nativeSegments.asSequence()
                            .filter { it.speaker >= 0 }
                            .groupBy { it.speaker }
                        val localSpeakerIds = segmentsBySpeaker.keys.sorted()
                        // The native diarizer has already done segmentation and local clustering.
                        // Re-embedding every short turn duplicates expensive CPU work on-device.
                        // Keep only the clearest long turn per local speaker; this is
                        // enough to build a cross-window identity sample without allowing
                        // a talkative speaker to dominate processing time.
                        val embeddingStartedAt = System.nanoTime()
                        var embeddingSampleCount = 0
                        val globalIds = localSpeakerIds.associateWith { localSpeakerId ->
                            val representativeTurn = segmentsBySpeaker[localSpeakerId]
                                ?.asSequence()
                                ?.filter { turn ->
                                    val durationMs = ((turn.end - turn.start) * 1000f).toLong()
                                    durationMs in 2_500L..14_000L
                                }
                                ?.maxByOrNull { it.end - it.start }
                            val vector = representativeTurn?.let { turn ->
                                val start = (turn.start * SAMPLE_RATE).toInt().coerceIn(0, samples.size)
                                val end = (turn.end * SAMPLE_RATE).toInt().coerceIn(start, samples.size)
                                if (end - start < SAMPLE_RATE * 2 / 1) null
                                else {
                                    val stream = embeddingExtractor.createStream()
                                    try {
                                        stream.acceptWaveform(samples.copyOfRange(start, end), SAMPLE_RATE)
                                        stream.inputFinished()
                                        if (!embeddingExtractor.isReady(stream)) null
                                        else embeddingExtractor.compute(stream).toList()
                                            .takeIf { it.size >= 64 && it.all(Float::isFinite) }
                                    } catch (_: Exception) {
                                        null
                                    } finally {
                                        stream.release()
                                    }
                                }
                            }
                            if (vector != null) embeddingSampleCount++
                            val activeRanges = segmentsBySpeaker[localSpeakerId].orEmpty().map { turn ->
                                val startMs = (turn.start * 1000f).toLong().coerceAtLeast(0L)
                                val endMs = (turn.end * 1000f).toLong().coerceAtLeast(startMs + 1L)
                                startMs to endMs
                            }
                            reconciler.assign(
                                localSpeakerId,
                                vector?.let(::listOf) ?: emptyList(),
                                activeRanges
                            )
                        }
                        val embeddingElapsedMs = (System.nanoTime() - embeddingStartedAt) / 1_000_000L

                        val windowStartMs = windowStartSample * 1000L / SAMPLE_RATE
                        val windowEndMs = windowEndSample * 1000L / SAMPLE_RATE
                        val lowerOwnershipMs = if (windowStartSample == 0L) 0L
                            else (windowStartSample + WINDOW_OVERLAP_SAMPLES / 2L) * 1000L / SAMPLE_RATE
                        val upperOwnershipMs = if (windowEndSample == sampleCount) durationMs
                            else minOf(sampleCount, windowStartSample + WINDOW_STEP_SAMPLES + WINDOW_OVERLAP_SAMPLES / 2L) * 1000L / SAMPLE_RATE

                        nativeSegments.forEach { turn ->
                            if (turn.speaker < 0) return@forEach
                            val localStartMs = (turn.start * 1000f).toLong().coerceAtLeast(0L)
                            val localEndMs = (turn.end * 1000f).toLong().coerceAtLeast(localStartMs + 1L)
                            val absoluteStartMs = (windowStartMs + localStartMs).coerceIn(0L, durationMs)
                            val absoluteEndMs = (windowStartMs + localEndMs).coerceIn(absoluteStartMs + 1L, durationMs.coerceAtLeast(absoluteStartMs + 1L))
                            val centerMs = absoluteStartMs + (absoluteEndMs - absoluteStartMs) / 2L
                            if (centerMs < lowerOwnershipMs || centerMs >= upperOwnershipMs) return@forEach
                            val globalId = globalIds[turn.speaker] ?: return@forEach
                            output += SpeakerTurn(
                                startMs = absoluteStartMs,
                                endMs = absoluteEndMs,
                                speakerId = globalId,
                                confidence = if (turn.confidence == -2f) 0f else turn.confidence.coerceIn(0f, 1f)
                            )
                        }

                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "window_completed",
                            operationId = operationId,
                            details = mapOf(
                                "windowIndex" to windowIndex,
                                "windowStartMs" to windowStartMs,
                                "windowEndMs" to windowEndMs,
                                "nativeTurnCount" to nativeSegments.size,
                                "localSpeakerCount" to localSpeakerIds.size,
                                "globalSpeakerCount" to globalIds.values.distinct().size,
                                "keptTurnCount" to output.size,
                                "nativeDurationMs" to (System.nanoTime() - nativeStartedAt) / 1_000_000L,
                                "embeddingDurationMs" to embeddingElapsedMs,
                                "embeddingSampleCount" to embeddingSampleCount,
                                "windowReadDurationMs" to windowReadDurationMs
                            )
                        )
                        windowIndex++
                        windowStartSample += WINDOW_STEP_SAMPLES
                        val checkpointStartedAt = System.nanoTime()
                        runCatching {
                            saveCheckpoint(checkpointFile, pcm16kMono.length(), windowCount, windowIndex, output, reconciler)
                            ActivityLog.record(
                                appContext, "ASR_DIARIZATION", "checkpoint_saved",
                                operationId = operationId,
                                details = mapOf(
                                    "nextWindowIndex" to windowIndex,
                                    "windowCount" to windowCount,
                                    "turnCount" to output.size,
                                    "checkpointBytes" to checkpointFile.length(),
                                    "checkpointElapsedMs" to (System.nanoTime() - checkpointStartedAt) / 1_000_000L
                                )
                            )
                        }.onFailure { error ->
                            ActivityLog.record(
                                appContext, "ASR_DIARIZATION", "checkpoint_save_failed", "WARN", operationId,
                                details = mapOf("nextWindowIndex" to windowIndex,
                                    "reason" to (error.localizedMessage ?: error.javaClass.simpleName)),
                                error = error
                            )
                        }
                        onProgress(0.70f + 0.28f * windowIndex.toFloat() / windowCount.coerceAtLeast(1))
                    }
                } finally {
                    pcm.close()
                }

                checkpointFile.delete()
                ActivityLog.record(
                    appContext, "ASR_DIARIZATION", "completed", operationId = operationId,
                    details = mapOf(
                        "turnCount" to output.size,
                        "speakerCount" to output.map { it.speakerId }.distinct().size,
                        "speakerIds" to output.map { it.speakerId }.distinct().sorted().joinToString(","),
                        "windowCount" to windowCount,
                        "totalElapsedMs" to (System.nanoTime() - startedAt) / 1_000_000L,
                        "model" to engineVersion
                    )
                )
                output.sortedBy { it.startMs }
            } finally {
                embeddingExtractor.release()
                diarizer.release()
            }
        }
    }


    private fun saveCheckpoint(
        checkpointFile: File,
        pcmBytes: Long,
        windowCount: Int,
        nextWindowIndex: Int,
        turns: List<SpeakerTurn>,
        reconciler: LongMeetingSpeakerReconciler
    ) {
        val savedTurns = org.json.JSONArray()
        turns.forEach { turn ->
            savedTurns.put(JSONObject().put("startMs", turn.startMs).put("endMs", turn.endMs)
                .put("speakerId", turn.speakerId).put("confidence", turn.confidence.toDouble()))
        }
        val payload = JSONObject().put("version", CHECKPOINT_VERSION).put("pcmBytes", pcmBytes)
            .put("windowCount", windowCount).put("nextWindowIndex", nextWindowIndex)
            .put("turns", savedTurns).put("reconciler", reconciler.exportState())
        val temporary = File(checkpointFile.parentFile, checkpointFile.name + ".tmp")
        FileOutputStream(temporary).use { stream ->
            stream.write(payload.toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        if (checkpointFile.exists()) checkpointFile.delete()
        check(temporary.renameTo(checkpointFile)) { "Không thể lưu checkpoint phân biệt người nói." }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Computes local 3D-Speaker embeddings for timestamped ASR chunks. Short or
     * overly broad chunks are skipped rather than creating weak identity samples.
     * The resulting vectors remain in the private transcript draft until the user
     * explicitly confirms a speaker assignment.
     */
    suspend fun embedSegments(
        pcm16kMono: File,
        segments: List<TranscriptSegment>
    ): List<TranscriptSegment> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (segments.isEmpty()) return@withLock segments
            val models = SpeakerDiarizationModelStore.ensureInstalled(appContext) { }
            val extractor = SpeakerEmbeddingExtractor(
                config = SpeakerEmbeddingExtractorConfig(
                    model = File(models, "speaker-embedding.onnx").absolutePath,
                    numThreads = minOf(2, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)),
                    provider = "cpu"
                )
            )
            try {
                java.io.RandomAccessFile(pcm16kMono, "r").use { pcm ->
                    segments.map { segment ->
                        val durationMs = segment.endMs - segment.startMs
                        if (durationMs !in 2_500L..14_000L) return@map segment
                        val startSample = (segment.startMs * SAMPLE_RATE / 1_000L).coerceAtLeast(0L)
                        val endSample = (segment.endMs * SAMPLE_RATE / 1_000L)
                            .coerceAtMost(pcm.length() / 2L)
                        val sampleCount = (endSample - startSample).toInt()
                        if (sampleCount <= 0) return@map segment
                        val samples = FloatArray(sampleCount)
                        pcm.seek(startSample * 2L)
                        for (index in samples.indices) {
                            samples[index] = pcm.readShort().toFloat() / 32768f
                        }
                        val stream = extractor.createStream()
                        try {
                            stream.acceptWaveform(samples, SAMPLE_RATE)
                            stream.inputFinished()
                            if (!extractor.isReady(stream)) segment
                            else {
                                val vector = extractor.compute(stream).toList()
                                if (vector.isEmpty() || vector.any { !it.isFinite() }) segment
                                else segment.copy(speakerEmbedding = vector)
                            }
                        } finally {
                            stream.release()
                        }
                    }
                }
            } finally {
                extractor.release()
            }
        }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val PYANNOTE_WINDOW_SHIFT_RATIO = 0.18f
        const val WINDOW_SAMPLES = SAMPLE_RATE.toLong() * 60L * 5L
        const val WINDOW_OVERLAP_SAMPLES = SAMPLE_RATE.toLong() * 30L
        const val WINDOW_STEP_SAMPLES = WINDOW_SAMPLES - WINDOW_OVERLAP_SAMPLES
        // Keep each JNI FloatArray small; reserve headroom for ONNX tensors and the Android UI.
        const val MIN_FREE_HEAP_RESERVE_BYTES = 48L * 1024L * 1024L
        const val CHECKPOINT_VERSION = 1
    }
}

private object SpeakerDiarizationModelStore {
    private const val MANIFEST = "speaker-diarization/MODEL_MANIFEST.json"

    suspend fun ensureInstalled(context: Context, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val manifest = context.assets.open(MANIFEST).bufferedReader().use { it.readText() }
                .let(::JSONObject)
            val version = manifest.getString("modelVersion")
            require(version.matches(Regex("[A-Za-z0-9._-]{1,100}")))
            val root = File(context.filesDir, "asr-models/speaker-diarization")
            val directory = File(root, version).apply { mkdirs() }
            val archive = File(directory, "segmentation.tar.bz2")
            val embedding = File(directory, "speaker-embedding.onnx")
            val segmentation = File(directory, "segmentation.int8.onnx")

            downloadVerified(
                manifest.getString("segmentationUrl"),
                archive,
                manifest.getLong("segmentationSize"),
                manifest.getString("segmentationSha256"),
                onProgress,
                0f,
                0.35f
            )
            downloadVerified(
                manifest.getString("embeddingUrl"),
                embedding,
                manifest.getLong("embeddingSize"),
                manifest.getString("embeddingSha256"),
                onProgress,
                0.35f,
                0.95f
            )
            if (!segmentation.isFile || segmentation.length() == 0L) {
                TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive)))).use { tar ->
                    while (true) {
                        val entry = tar.nextTarEntry ?: break
                        if (!entry.isDirectory && entry.name.endsWith("/model.int8.onnx")) {
                            FileOutputStream(segmentation).use { output -> tar.copyTo(output) }
                            break
                        }
                    }
                }
            }
            require(segmentation.isFile && segmentation.length() > 0L) {
                "Không tìm thấy model.int8.onnx trong gói phân đoạn giọng nói."
            }
            onProgress(1f)
            directory
        }

    private fun downloadVerified(
        rawUrl: String,
        destination: File,
        expectedSize: Long,
        expectedHash: String,
        onProgress: (Float) -> Unit,
        progressStart: Float,
        progressEnd: Float
    ) {
        val url = URL(rawUrl)
        require(url.protocol == "https" && url.host == "github.com") {
            "Nguồn mô hình phân biệt người nói không được phép."
        }
        require(expectedSize > 0L && expectedHash.matches(Regex("[a-fA-F0-9]{64}")))
        if (destination.isFile && destination.length() == expectedSize &&
            sha256(destination).equals(expectedHash, ignoreCase = true)
        ) return

        destination.parentFile?.mkdirs()
        val partial = File(destination.parentFile, destination.name + ".part")
        destination.delete()
        partial.delete()
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 90_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mnote-Offline-Diarization")
        }
        try {
            connection.connect()
            require(connection.responseCode in 200..299) {
                "Không tải được mô hình phân biệt người nói: HTTP ${connection.responseCode}."
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        bytes += count
                        val fraction = (bytes.toFloat() / expectedSize).coerceIn(0f, 1f)
                        onProgress(progressStart + (progressEnd - progressStart) * fraction)
                    }
                    output.fd.sync()
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            require(bytes == expectedSize && actualHash.equals(expectedHash, ignoreCase = true)) {
                "Tệp mô hình phân biệt người nói không khớp kích thước/checksum."
            }
            check(partial.renameTo(destination)) { "Không thể cài đặt mô hình phân biệt người nói." }
        } finally {
            connection.disconnect()
            partial.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
