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
            // The Sherpa Kotlin API accepts a FloatArray. Bound peak memory on phones;
            // ASR remains available for longer meetings when diarization is skipped.
            require(sampleCount <= MAX_SAMPLES) {
                "Bản ghi dài hơn giới hạn an toàn 45 phút cho phân biệt người nói ở phiên bản này. Transcript ASR vẫn được giữ nguyên."
            }

            ActivityLog.record(
                appContext, "ASR_DIARIZATION", "started", operationId = operationId,
                details = mapOf(
                    "sampleCount" to sampleCount,
                    "durationMs" to (sampleCount * 1000L / SAMPLE_RATE),
                    "pcmBytes" to pcm16kMono.length()
                )
            )
            val models = SpeakerDiarizationModelStore.ensureInstalled(appContext, onProgress)
            ActivityLog.record(
                appContext, "ASR_DIARIZATION", "models_ready", operationId = operationId,
                details = mapOf("modelDirectory" to models.name)
            )
            val runtime = Runtime.getRuntime()
            val freeHeapBytes = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            val sampleArrayBytes = sampleCount * Float.SIZE_BYTES
            val safetyReserveBytes = MIN_FREE_HEAP_RESERVE_BYTES
            ActivityLog.record(
                appContext, "ASR_DIARIZATION", "memory_check", operationId = operationId,
                details = mapOf(
                    "freeHeapBytes" to freeHeapBytes,
                    "sampleArrayBytes" to sampleArrayBytes,
                    "requiredReserveBytes" to safetyReserveBytes,
                    "maxHeapBytes" to runtime.maxMemory()
                )
            )
            require(freeHeapBytes >= sampleArrayBytes + safetyReserveBytes) {
                "Thiết bị không còn đủ bộ nhớ an toàn để phân biệt người nói cho bản ghi này. Transcript ASR vẫn được giữ nguyên."
            }
            val samples = try {
                FloatArray(sampleCount.toInt())
            } catch (error: OutOfMemoryError) {
                ActivityLog.record(
                    appContext, "ASR_DIARIZATION", "sample_allocation_oom", "WARN", operationId,
                    details = mapOf("sampleArrayBytes" to sampleArrayBytes)
                )
                throw IllegalStateException(
                    "Không đủ RAM để chuẩn bị âm thanh cho phân biệt người nói. Transcript ASR vẫn được giữ nguyên.",
                    error
                )
            }
            DataInputStream(BufferedInputStream(FileInputStream(pcm16kMono))).use { input ->
                for (index in samples.indices) samples[index] = input.readShort().toFloat() / 32768f
            }
            ActivityLog.record(
                appContext, "ASR_DIARIZATION", "samples_loaded", operationId = operationId,
                details = mapOf("sampleCount" to samples.size, "durationMs" to (System.nanoTime() - startedAt) / 1_000_000L)
            )

            val config = OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                        model = File(models, "segmentation.int8.onnx").absolutePath,
                        windowShiftRatio = 0.1f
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

            val diarizer = OfflineSpeakerDiarization(config = config)
            try {
                require(diarizer.sampleRate() == SAMPLE_RATE) {
                    "Mô hình phân biệt người nói yêu cầu âm thanh 16 kHz."
                }
                onProgress(0.70f)
                ActivityLog.record(
                    appContext, "ASR_DIARIZATION", "native_process_started", operationId = operationId,
                    details = mapOf(
                        "sampleCount" to samples.size,
                        "elapsedMs" to (System.nanoTime() - startedAt) / 1_000_000L
                    )
                )
                val nativeStartedAt = System.nanoTime()
                val nativeSegments = try {
                    diarizer.process(samples)
                } catch (error: OutOfMemoryError) {
                    ActivityLog.record(
                        appContext, "ASR_DIARIZATION", "native_process_oom", "ERROR", operationId,
                        details = mapOf("elapsedMs" to (System.nanoTime() - nativeStartedAt) / 1_000_000L),
                        error = error
                    )
                    throw IllegalStateException(
                        "Bộ phân biệt người nói đã hết bộ nhớ khi xử lý. Transcript ASR vẫn được giữ nguyên.",
                        error
                    )
                }
                ActivityLog.record(
                    appContext, "ASR_DIARIZATION", "native_process_completed", operationId = operationId,
                    details = mapOf(
                        "segmentCount" to nativeSegments.size,
                        "speakerCount" to nativeSegments.asSequence().map { it.speaker }.filter { it >= 0 }.distinct().count(),
                        "speakerIds" to nativeSegments.asSequence().map { it.speaker }.filter { it >= 0 }.distinct().sorted().joinToString(","),
                        "nativeDurationMs" to (System.nanoTime() - nativeStartedAt) / 1_000_000L,
                        "totalElapsedMs" to (System.nanoTime() - startedAt) / 1_000_000L
                    )
                )
                nativeSegments.forEachIndexed { index, segment ->
                    val startMs = (segment.start * 1000f).toLong().coerceAtLeast(0L)
                    val endMs = (segment.end * 1000f).toLong().coerceAtLeast(startMs + 1L)
                    ActivityLog.record(
                        appContext, "ASR_DIARIZATION", "native_turn",
                        outcome = if (segment.speaker >= 0) "OK" else "WARN",
                        operationId = operationId,
                        details = mapOf(
                            "turnIndex" to index,
                            "startMs" to startMs,
                            "endMs" to endMs,
                            "speakerId" to if (segment.speaker >= 0) "speaker-${segment.speaker}" else "unassigned",
                            "confidencePercent" to if (segment.confidence == -2f) -1 else (segment.confidence.coerceIn(0f, 1f) * 100f).toInt()
                        )
                    )
                }
                nativeSegments.mapNotNull { segment ->
                    val start = (segment.start * 1000f).toLong().coerceAtLeast(0L)
                    val end = (segment.end * 1000f).toLong().coerceAtLeast(start + 1L)
                    if (segment.speaker < 0 || end <= start) null else SpeakerTurn(
                        startMs = start,
                        endMs = end,
                        speakerId = "speaker-${segment.speaker}",
                        // Sherpa uses -2 when confidence is unavailable; do not fabricate a usable score.
                        confidence = if (segment.confidence == -2f) 0f else segment.confidence.coerceIn(0f, 1f)
                    )
                }
            } finally {
                diarizer.release()
            }
        }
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
                        if (durationMs !in 1_500L..20_000L) return@map segment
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
        const val MAX_SAMPLES = SAMPLE_RATE.toLong() * 60L * 45L
        // Reserve headroom for ONNX native tensors, JVM objects, Compose, and the OS.
        const val MIN_FREE_HEAP_RESERVE_BYTES = 192L * 1024L * 1024L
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
