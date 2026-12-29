package com.donglq.meetingnote.asr

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.donglq.meetingnote.ActivityLog
import com.donglq.meetingnote.sync.VaultOperationCoordinator
import com.donglq.meetingnote.core.asr.AsrCapabilities
import com.donglq.meetingnote.core.asr.AsrEngine
import com.donglq.meetingnote.core.asr.AsrResult
import com.donglq.meetingnote.core.asr.TranscriptSegment
import com.donglq.meetingnote.core.asr.SpeakerTranscriptAligner
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.io.FileOutputStream
import java.io.FileInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Gipformer 1.5 INT8 using the locally installed, integrity-verified model.
 */
class GipformerAsrEngine(context: Context) : AsrEngine {
    private val appContext = context.applicationContext
    private val recognizerMutex = Mutex()
    @Volatile private var recognizer: OfflineRecognizer? = null
    private val speakerDiarizer = SherpaSpeakerDiarizationEngine(appContext)

    override val engineId: String = "gipformer-1.5"
    override val engineVersion: String = "68M-int8 / sherpa-onnx-2.0.4"
    override val capabilities = AsrCapabilities(
        segmentTimestamps = true,
        wordTimestamps = false,
        streaming = false,
        speakerLabels = true
    )

    override suspend fun transcribe(
        audio: java.io.InputStream,
        mimeType: String?,
        onProgress: (Float) -> Unit
    ): AsrResult = withContext(Dispatchers.IO) {
        // Serialize heavy local inference with Vault work. This avoids OneDrive
        // token/catalog allocations competing with the native ASR/diarization models.
        VaultOperationCoordinator.withMeasuredLock(
            operation = "offline-asr",
            onDiagnostic = { message ->
                ActivityLog.record(
                    appContext, "ASR_ENGINE", "vault_coordination",
                    details = mapOf("message" to message)
                )
            }
        ) {
        recognizerMutex.withLock {
            val startedAt = System.nanoTime()
            val operationId = ActivityLog.newOperationId()
            val temporaryAudio = File.createTempFile("meetingnote-asr-", ".audio", appContext.cacheDir)
            val temporaryPcm = File.createTempFile("meetingnote-asr-", ".pcm", appContext.cacheDir)
            ActivityLog.record(
                appContext, "ASR_ENGINE", "pipeline_started", operationId = operationId,
                details = mapOf("model" to engineVersion)
            )
            try {
                onProgress(0.01f)
                val modelDirectory = GipformerModelStore.ensureInstalled(appContext) { fraction ->
                    onProgress(0.02f + 0.18f * fraction.coerceIn(0f, 1f))
                }
                ActivityLog.record(
                    appContext, "ASR_ENGINE", "model_ready", operationId = operationId,
                    details = mapOf("model" to engineVersion)
                )
                onProgress(0.20f)
                audio.use { input ->
                    FileOutputStream(temporaryAudio).buffered().use { output ->
                        input.copyTo(output)
                    }
                }
                ActivityLog.record(
                    appContext, "ASR_ENGINE", "audio_staged", operationId = operationId,
                    details = mapOf("bytes" to temporaryAudio.length())
                )

                onProgress(0.22f)
                val audioDecodeStartedAt = System.nanoTime()
                val sampleCount = AndroidAudioDecoder.decodeToMono16k(appContext, temporaryAudio, temporaryPcm, operationId) { fraction ->
                    onProgress(0.22f + 0.22f * fraction.coerceIn(0f, 1f))
                }
                val audioDecodeElapsedMs = (System.nanoTime() - audioDecodeStartedAt) / 1_000_000L
                require(sampleCount > 0L) { "Tệp âm thanh không có dữ liệu tiếng nói có thể giải mã." }
                ActivityLog.record(
                    appContext, "ASR_ENGINE", "audio_decoded", operationId = operationId,
                    details = mapOf(
                        "durationMs" to (sampleCount * 1000L / TARGET_SAMPLE_RATE),
                        "bytes" to temporaryPcm.length(),
                        "decodeElapsedMs" to audioDecodeElapsedMs
                    )
                )
                onProgress(0.45f)

                val activeRecognizer = recognizer ?: createRecognizer(modelDirectory).also { recognizer = it }
                // Segment by acoustic activity/pause locations, not fixed 10-second
                // transcript boundaries. Only frame-level RMS values are held in memory;
                // PCM is read from disk one bounded region at a time.
                val acousticRegions = SpeechSegmenter.split(temporaryPcm, TARGET_SAMPLE_RATE)
                require(acousticRegions.isNotEmpty()) { "Không xác định được vùng âm thanh để nhận dạng." }
                ActivityLog.record(
                    appContext, "ASR_ENGINE", "acoustic_segmentation_completed", operationId = operationId,
                    details = mapOf(
                        "regionCount" to acousticRegions.size,
                        "durationMs" to (sampleCount * 1000L / TARGET_SAMPLE_RATE),
                        "maxRegionMs" to acousticRegions.maxOf { (it.last - it.first + 1L) * 1000L / TARGET_SAMPLE_RATE }
                    )
                )
                val chunkDecodeStartedAt = System.nanoTime()
                var pcmReadElapsedMs = 0L
                var modelInferenceElapsedMs = 0L
                val rawChunks = ArrayList<TranscriptSegment>()
                java.io.RandomAccessFile(temporaryPcm, "r").use { pcm ->
                    acousticRegions.forEachIndexed { regionIndex, region ->
                        val startSample = region.first.toLong()
                        val count = (region.last.toLong() - startSample + 1L).toInt()
                        // RandomAccessFile.readShort() performs a tiny read for every
                        // sample. On a 40-minute recording that means tens of millions
                        // of small reads. Read each bounded PCM region in one operation,
                        // then convert the in-memory bytes to floats.
                        val pcmReadStartedAt = System.nanoTime()
                        pcm.seek(startSample * 2L)
                        val pcmBytes = ByteArray(count * 2)
                        pcm.readFully(pcmBytes)
                        val sampleBuffer = ByteBuffer.wrap(pcmBytes).order(ByteOrder.BIG_ENDIAN)
                        val chunk = FloatArray(count) {
                            sampleBuffer.short.toFloat() / 32768.0f
                        }
                        pcmReadElapsedMs += (System.nanoTime() - pcmReadStartedAt) / 1_000_000L
                        val stream = activeRecognizer.createStream()
                        try {
                            stream.acceptWaveform(chunk, TARGET_SAMPLE_RATE)
                            val inferenceStartedAt = System.nanoTime()
                            activeRecognizer.decode(stream)
                            val rawText = activeRecognizer.getResult(stream).text.trim()
                            modelInferenceElapsedMs += (System.nanoTime() - inferenceStartedAt) / 1_000_000L
                            if (rawText.isNotEmpty()) {
                                val startMs = startSample * 1000L / TARGET_SAMPLE_RATE
                                val endMs = (startSample + count) * 1000L / TARGET_SAMPLE_RATE
                                val previous = rawChunks.lastOrNull()
                                val textWithoutOverlap = if (previous != null && previous.endMs > startMs) {
                                    removeRecognizedOverlap(previous.text, rawText)
                                } else rawText
                                if (textWithoutOverlap.isNotBlank()) {
                                    rawChunks += TranscriptSegment(
                                        startMs = startMs,
                                        endMs = endMs,
                                        text = textWithoutOverlap,
                                        rawText = rawText
                                    )
                                }
                            }
                        } finally {
                            stream.release()
                        }
                        onProgress(0.45f + 0.52f * (regionIndex + 1).toFloat() / acousticRegions.size.toFloat())
                    }
                }
                ActivityLog.record(
                    appContext, "ASR_ENGINE", "chunks_decoded", operationId = operationId,
                    details = mapOf(
                        "segmentCount" to rawChunks.size,
                        "decodeElapsedMs" to (System.nanoTime() - chunkDecodeStartedAt) / 1_000_000L,
                        "pcmReadElapsedMs" to pcmReadElapsedMs,
                        "modelInferenceElapsedMs" to modelInferenceElapsedMs,
                        "averageChunkMs" to if (rawChunks.isEmpty()) 0L
                            else (System.nanoTime() - chunkDecodeStartedAt) / 1_000_000L / rawChunks.size
                    )
                )

                val recognizedSegments = AsrChunkNormalizer.normalize(rawChunks)
                    .map { segment ->
                        val learned = AsrLearningStore.apply(appContext, segment.text)
                        segment.copy(text = TranscriptTextFormatter.format(learned))
                    }
                    .filter { it.text.isNotBlank() }

                // Speaker diarization is a separate, local pass. If its model is unavailable
                // or the recording exceeds the safe memory budget, preserve the ASR transcript.
                val diarizationStartedAt = System.nanoTime()
                ActivityLog.record(
                    appContext, "ASR_DIARIZATION", "pipeline_started", operationId = operationId,
                    details = mapOf(
                        "recognizedSegments" to recognizedSegments.size,
                        "audioDurationMs" to (sampleCount * 1000L / TARGET_SAMPLE_RATE)
                    )
                )
                val segments = try {
                    onProgress(0.97f)
                    val turns = speakerDiarizer.diarize(temporaryPcm) { fraction ->
                        onProgress(0.97f + 0.02f * fraction.coerceIn(0f, 1f))
                    }
                    val alignment = SpeakerTranscriptAligner.alignWithDiagnostics(recognizedSegments, turns)
                    val aligned = alignment.segments
                    val alignmentReasonCounts = alignment.diagnostics.groupingBy { it.reason }.eachCount()
                    ActivityLog.record(
                        appContext, "ASR_DIARIZATION", "transcript_alignment_completed",
                        operationId = operationId,
                        details = mapOf(
                            "segmentCount" to alignment.segments.size,
                            "assignedCount" to alignment.segments.count { it.speakerId != null },
                            "unassignedCount" to alignment.segments.count { it.speakerId == null },
                            "reasonCounts" to alignmentReasonCounts.entries
                                .sortedBy { it.key }
                                .joinToString(",") { "${it.key}=${it.value}" }
                        )
                    )
                    val embedded = if (!SpeakerProfileStore.hasMatchableProfiles(appContext)) {
                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "embedding_pass_skipped_no_profiles",
                            operationId = operationId,
                            details = mapOf("reason" to "no_confirmed_local_speaker_profiles")
                        )
                        aligned
                    } else try {
                        val embeddingStartedAt = System.nanoTime()
                        speakerDiarizer.embedSegments(temporaryPcm, aligned).also { embeddedResult ->
                            ActivityLog.record(
                                appContext, "ASR_DIARIZATION", "profile_embedding_completed",
                                operationId = operationId,
                                details = mapOf(
                                    "embeddedSegments" to embeddedResult.count { it.speakerEmbedding != null },
                                    "elapsedMs" to (System.nanoTime() - embeddingStartedAt) / 1_000_000L
                                )
                            )
                        }
                    } catch (error: OutOfMemoryError) {
                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "embedding_pass_skipped_oom", "WARN", operationId,
                            details = mapOf("fallback" to "keep_diarization_labels"),
                            error = error
                        )
                        aligned
                    } catch (error: Exception) {
                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "embedding_pass_skipped", "WARN", operationId,
                            details = mapOf("reason" to (error.localizedMessage ?: error.javaClass.simpleName)),
                            error = error
                        )
                        aligned
                    }
                    val profileMatched = SpeakerProfileStore.applyMatches(appContext, embedded)
                    ActivityLog.record(
                        appContext, "ASR_DIARIZATION", "local_profile_matching", operationId = operationId,
                        details = mapOf(
                            "embeddedSegments" to embedded.count { it.speakerEmbedding != null },
                            "profileMatchedSegments" to profileMatched.indices.count {
                                profileMatched[it].speakerId?.startsWith("profile:") == true &&
                                    profileMatched[it].speakerId != aligned[it].speakerId
                            }
                        )
                    )
                    turns.groupBy { it.speakerId }.toSortedMap().forEach { (speakerId, speakerTurns) ->
                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "cluster_summary", operationId = operationId,
                            details = mapOf(
                                "bestSpeakerId" to speakerId,
                                "speakerTurnCount" to speakerTurns.size,
                                "clusterDurationMs" to speakerTurns.sumOf { (it.endMs - it.startMs).coerceAtLeast(0L) },
                                "averageConfidencePercent" to (speakerTurns.map { it.confidence }.average() * 100.0).toInt()
                            )
                        )
                    }
                    alignment.diagnostics.forEachIndexed { index, diagnostic ->
                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "segment_alignment",
                            outcome = if (diagnostic.reason == "assigned") "OK" else "WARN",
                            operationId = operationId,
                            details = mapOf(
                                "segmentIndex" to index,
                                "startMs" to diagnostic.startMs,
                                "endMs" to diagnostic.endMs,
                                "bestSpeakerId" to diagnostic.bestSpeakerId,
                                "bestOverlapMs" to diagnostic.bestOverlapMs,
                                "secondOverlapMs" to diagnostic.secondOverlapMs,
                                "coveragePercent" to diagnostic.coveragePercent,
                                "alignmentReason" to diagnostic.reason
                            )
                        )
                    }
                    ActivityLog.record(
                        appContext, "ASR_DIARIZATION", "completed", operationId = operationId,
                        details = mapOf(
                            "turnCount" to turns.size,
                            "speakerCount" to turns.map { it.speakerId }.distinct().size,
                            "speakerIds" to turns.map { it.speakerId }.distinct().sorted().joinToString(","),
                            "labelledSegments" to aligned.count { it.speakerId != null },
                            "unlabelledSegments" to aligned.count { it.speakerId == null },
                            "model" to speakerDiarizer.engineVersion
                        )
                    )
                    profileMatched
                } catch (error: OutOfMemoryError) {
                    // A native/JVM allocation failure during the optional speaker pass must
                    // not discard the already decoded transcript. Do not retry diarization.
                    runCatching {
                        ActivityLog.record(
                            appContext, "ASR_DIARIZATION", "skipped_oom", "ERROR", operationId,
                            details = mapOf(
                                "reason" to (error.localizedMessage ?: error.javaClass.simpleName),
                                "elapsedMs" to (System.nanoTime() - diarizationStartedAt) / 1_000_000L,
                                "fallbackSegments" to recognizedSegments.size
                            ),
                            error = error
                        )
                    }
                    recognizedSegments
                } catch (error: Exception) {
                    ActivityLog.record(
                        appContext, "ASR_DIARIZATION", "skipped", "WARN", operationId,
                        details = mapOf(
                            "reason" to (error.localizedMessage ?: error.javaClass.simpleName),
                            "elapsedMs" to (System.nanoTime() - diarizationStartedAt) / 1_000_000L,
                            "fallbackSegments" to recognizedSegments.size
                        ),
                        error = error
                    )
                    recognizedSegments
                }

                // Empty decode output is a failed ASR pass, not a successful transcript.
                require(segments.isNotEmpty()) {
                    val durationSeconds = sampleCount / TARGET_SAMPLE_RATE
                    val peak = pcmPeak(temporaryPcm)
                    if (peak < 0.002f) {
                        "Đã đọc tệp âm thanh nhưng PCM giải mã gần như im lặng " +
                            "(đỉnh tín hiệu ${(peak * 32768f).toInt()}/32768, ${durationSeconds}s). " +
                            "Không tạo transcript; hãy kiểm tra tệp WAV/codec."
                    } else {
                        "Đã giải mã ${durationSeconds}s âm thanh (đỉnh tín hiệu ${(peak * 32768f).toInt()}/32768), " +
                            "nhưng Gipformer không nhận dạng được từ nào. Không có transcript nào được lưu."
                    }
                }
                onProgress(1f)
                ActivityLog.record(
                    appContext, "ASR_ENGINE", "normalization_completed", operationId = operationId,
                    details = mapOf(
                        "segmentCount" to segments.size,
                        "textChars" to segments.sumOf { it.text.length },
                        "durationMs" to ((System.nanoTime() - startedAt) / 1_000_000L)
                    )
                )

                AsrResult(
                    segments = segments,
                    processingTimeMs = (System.nanoTime() - startedAt) / 1_000_000L,
                    engineId = engineId,
                    engineVersion = engineVersion
                )
            } catch (error: Throwable) {
                ActivityLog.record(appContext, "ASR_ENGINE", "pipeline_failed", "ERROR", operationId, error = error)
                throw error
            } finally {
                temporaryAudio.delete()
                temporaryPcm.delete()
            }
        }
        }
    }

    /** Peak absolute PCM16 sample, used to distinguish silent decoder output from model failure. */
    /** Removes exact repeated word prefixes caused by the small acoustic overlap between windows. */
    private fun removeRecognizedOverlap(previousText: String, currentText: String): String {
        val previousWords = previousText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val currentWords = currentText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val maxOverlap = minOf(6, previousWords.size, currentWords.size)
        for (count in maxOverlap downTo 1) {
            val left = previousWords.takeLast(count).joinToString(" ") { it.trim { c -> !c.isLetterOrDigit() }.lowercase() }
            val right = currentWords.take(count).joinToString(" ") { it.trim { c -> !c.isLetterOrDigit() }.lowercase() }
            if (left.isNotBlank() && left == right) return currentWords.drop(count).joinToString(" ")
        }
        return currentText
    }

    private fun pcmPeak(file: File): Float {
        var peak = 0
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            while (true) {
                val sample = try { input.readShort().toInt() } catch (_: java.io.EOFException) { break }
                peak = maxOf(peak, kotlin.math.abs(sample))
            }
        }
        return peak / 32768f
    }

    suspend fun transcribePcmWindow(pcmBytes: ByteArray, startSample: Long): TranscriptSegment? =
        withContext(Dispatchers.IO) {
            recognizerMutex.withLock {
                val sampleCount = pcmBytes.size / 2
                if (sampleCount <= 0) return@withLock null
                val operationId = ActivityLog.newOperationId()
                val startedAt = System.nanoTime()
                ActivityLog.record(
                    appContext, "ASR_LIVE", "window_started", operationId = operationId,
                    details = mapOf("startSample" to startSample, "sampleCount" to sampleCount)
                )
                val activeRecognizer = recognizer ?: run {
                    val modelDirectory = GipformerModelStore.ensureInstalled(appContext)
                    createRecognizer(modelDirectory).also { recognizer = it }
                }
                val buffer = ByteBuffer.wrap(pcmBytes, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
                val samples = FloatArray(sampleCount) { buffer.short.toFloat() / 32768.0f }
                val stream = activeRecognizer.createStream()
                try {
                    stream.acceptWaveform(samples, TARGET_SAMPLE_RATE)
                    activeRecognizer.decode(stream)
                    val rawText = activeRecognizer.getResult(stream).text.trim()
                    val result = if (rawText.isEmpty()) null else {
                        val startMs = startSample * 1000L / TARGET_SAMPLE_RATE
                        val endMs = (startSample + sampleCount) * 1000L / TARGET_SAMPLE_RATE
                        val normalized = AsrChunkNormalizer.normalize(
                            listOf(TranscriptSegment(startMs, endMs, rawText, rawText = rawText))
                        ).firstOrNull() ?: return@withLock null
                        normalized.copy(
                            text = TranscriptTextFormatter.format(AsrLearningStore.apply(appContext, normalized.text))
                        )
                    }
                    ActivityLog.record(
                        appContext, "ASR_LIVE", "window_completed", operationId = operationId,
                        details = mapOf(
                            "hasText" to (result != null),
                            "textChars" to (result?.text?.length ?: 0),
                            "durationMs" to ((System.nanoTime() - startedAt) / 1_000_000L)
                        )
                    )
                    result
                } finally {
                    stream.release()
                }
            }
        }

    private fun createRecognizer(modelDirectory: File): OfflineRecognizer {
        val model = OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = File(modelDirectory, "encoder.int8.onnx").absolutePath,
                decoder = File(modelDirectory, "decoder.int8.onnx").absolutePath,
                joiner = File(modelDirectory, "joiner.int8.onnx").absolutePath
            ),
            tokens = File(modelDirectory, "tokens.txt").absolutePath,
            numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2)),
            modelType = "transducer"
        )
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = TARGET_SAMPLE_RATE, featureDim = 80),
            modelConfig = model,
            decodingMethod = "modified_beam_search",
            maxActivePaths = 4
        )
        return OfflineRecognizer(config = config)
    }

    private companion object {
        const val TARGET_SAMPLE_RATE = 16_000
    }
}

/**
 * Uses Android's local MediaExtractor/MediaCodec decoder, then streams PCM
 * frames through a small linear resampler. No external audio service/library.
 */
private object AndroidAudioDecoder {
    fun decodeToMono16k(context: Context, file: File, pcmOutput: File, operationId: String, onProgress: (Float) -> Unit = {}): Long {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var decoderStarted = false
        var pcmStream: DataOutputStream? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var audioTrack = -1
            var inputFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    inputFormat = candidate
                    break
                }
            }
            require(audioTrack >= 0 && inputFormat != null) {
                "Không tìm thấy track âm thanh trong tệp đã chọn."
            }

            extractor.selectTrack(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: error("Không xác định được định dạng âm thanh.")
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()
            decoderStarted = true

            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION))
                inputFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L) else 0L
            var lastReportedProgress = 0f
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            val pcmOutputStream = DataOutputStream(BufferedOutputStream(FileOutputStream(pcmOutput)))
            pcmStream = pcmOutputStream
            val resampler = StreamingMonoResampler(sampleRate, TARGET_RATE, pcmOutputStream)
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var inputWaitNs = 0L
            var extractorReadNs = 0L
            var outputWaitNs = 0L
            var resamplerNs = 0L
            var inputBufferCount = 0L
            var outputBufferCount = 0L
            var decodedBytes = 0L

            while (!outputEnded) {
                if (!inputEnded) {
                    val inputWaitStarted = System.nanoTime()
                    val inputIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    inputWaitNs += System.nanoTime() - inputWaitStarted
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                            ?: error("Không lấy được input buffer của bộ giải mã.")
                        inputBuffer.clear()
                        val extractorReadStarted = System.nanoTime()
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        extractorReadNs += System.nanoTime() - extractorReadStarted
                        inputBufferCount++
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEnded = true
                        } else {
                            val sampleTimeUs = extractor.sampleTime
                            decoder.queueInputBuffer(
                                inputIndex, 0, sampleSize, sampleTimeUs, 0
                            )
                            if (durationUs > 0L) {
                                val fraction = (sampleTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
                                if (fraction - lastReportedProgress >= 0.005f) {
                                    lastReportedProgress = fraction
                                    onProgress(fraction)
                                }
                            }
                            extractor.advance()
                        }
                    }
                }

                val outputWaitStarted = System.nanoTime()
                val outputIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                outputWaitNs += System.nanoTime() - outputWaitStarted
                when (outputIndex) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = decoder.outputFormat
                        sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channelCount = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        resampler.verifyInputRate(sampleRate)
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outputIndex >= 0) {
                        val outputBuffer = decoder.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && info.size > 0) {
                            outputBufferCount++
                            decodedBytes += info.size.toLong()
                            val resamplerStarted = System.nanoTime()
                            val data = outputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                            data.position(info.offset)
                            data.limit(info.offset + info.size)
                            resampler.consume(
                                data.slice().order(ByteOrder.LITTLE_ENDIAN),
                                channelCount,
                                pcmEncoding
                            )
                            resamplerNs += System.nanoTime() - resamplerStarted
                        }
                        outputEnded = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            resampler.flush()
            pcmOutputStream.flush()
            val sampleCount = pcmOutput.length() / 2L
            ActivityLog.record(
                context, "ASR_ENGINE", "audio_decode_breakdown", operationId = operationId,
                details = mapOf(
                    "inputWaitMs" to inputWaitNs / 1_000_000L,
                    "extractorReadMs" to extractorReadNs / 1_000_000L,
                    "outputWaitMs" to outputWaitNs / 1_000_000L,
                    "resamplerMs" to resamplerNs / 1_000_000L,
                    "inputBufferCount" to inputBufferCount,
                    "outputBufferCount" to outputBufferCount,
                    "decodedBytes" to decodedBytes,
                    "pcmBytes" to pcmOutput.length(),
                    "inputMime" to mime,
                    "inputSampleRate" to inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    "inputChannels" to inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                )
            )
            require(sampleCount > 0L) { "Không giải mã được dữ liệu PCM từ tệp âm thanh." }
            return sampleCount
        } finally {
            runCatching { pcmStream?.close() }
            if (decoderStarted) runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            extractor.release()
        }
    }

    private const val TARGET_RATE = 16_000
    private const val TIMEOUT_US = 10_000L
}

/** Downmixes PCM to mono and resamples without retaining the full-rate source. */
private class StreamingMonoResampler(
    private val inputRate: Int,
    private val outputRate: Int,
    private val output: DataOutputStream
) {
    private val step = inputRate.toDouble() / outputRate.toDouble()
    private var sourceIndex = 0L
    private var previousSample: Float? = null
    private var nextOutputPosition = 0.0
    // Avoid tens of millions of tiny DataOutputStream.writeShort() calls.
    // Buffer PCM16 bytes and write them in large contiguous blocks instead.
    private val pendingBytes = ByteArray(32 * 1024)
    private var pendingCount = 0

    fun verifyInputRate(actualRate: Int) {
        require(actualRate == inputRate) {
            "Tần số lấy mẫu thay đổi trong khi giải mã âm thanh."
        }
    }

    fun consume(buffer: ByteBuffer, channels: Int, encoding: Int) {
        require(channels > 0) { "Số kênh âm thanh không hợp lệ." }
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> error("Định dạng PCM chưa được hỗ trợ: " + encoding)
        }
        val frameBytes = bytesPerSample * channels
        // For integer-ratio PCM16 downsampling (notably 48 kHz -> 16 kHz),
        // the linear resampler below emits source frames 0, ratio, 2*ratio...
        // Avoid Float/Double interpolation for every input frame while emitting
        // exactly the same quantized samples as push() would emit.
        val integerPcm16Ratio = if (
            encoding == AudioFormat.ENCODING_PCM_16BIT &&
            inputRate > outputRate &&
            inputRate % outputRate == 0
        ) inputRate / outputRate else 0
        if (integerPcm16Ratio > 0) {
            while (buffer.remaining() >= frameBytes) {
                var mono = 0f
                repeat(channels) {
                    mono += buffer.short.toFloat() / 32768.0f
                }
                mono /= channels
                if (sourceIndex % integerPcm16Ratio.toLong() == 0L) {
                    writeSample(mono)
                }
                previousSample = mono
                sourceIndex++
            }
            return
        }
        while (buffer.remaining() >= frameBytes) {
            var mono = 0f
            repeat(channels) {
                val value = when (encoding) {
                    AudioFormat.ENCODING_PCM_16BIT -> buffer.short.toFloat() / 32768.0f
                    AudioFormat.ENCODING_PCM_FLOAT -> buffer.float
                    else -> ((buffer.get().toInt() and 0xff) - 128) / 128.0f
                }
                mono += value
            }
            push(mono / channels)
        }
    }

    private fun push(sample: Float) {
        val previous = previousSample
        if (previous == null) {
            previousSample = sample
            writeSample(sample)
            nextOutputPosition = step
            sourceIndex = 1L
            return
        }

        val currentIndex = sourceIndex.toDouble()
        while (nextOutputPosition <= currentIndex) {
            val fraction = (nextOutputPosition - (currentIndex - 1.0)).coerceIn(0.0, 1.0)
            writeSample((previous + (sample - previous) * fraction.toFloat()).coerceIn(-1f, 1f))
            nextOutputPosition += step
        }
        previousSample = sample
        sourceIndex++
    }

    private fun writeSample(sample: Float) {
        val value = (sample.coerceIn(-1f, 1f) * 32767.0f).toInt()
        // Preserve DataOutputStream.writeShort's big-endian PCM file layout.
        pendingBytes[pendingCount++] = (value ushr 8).toByte()
        pendingBytes[pendingCount++] = value.toByte()
        if (pendingCount >= pendingBytes.size - 1) flush()
    }

    fun flush() {
        if (pendingCount == 0) return
        output.write(pendingBytes, 0, pendingCount)
        pendingCount = 0
    }
}

