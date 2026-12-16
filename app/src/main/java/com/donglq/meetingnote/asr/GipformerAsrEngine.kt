package com.donglq.meetingnote.asr

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.donglq.meetingnote.core.asr.AsrCapabilities
import com.donglq.meetingnote.core.asr.AsrEngine
import com.donglq.meetingnote.core.asr.AsrResult
import com.donglq.meetingnote.core.asr.TranscriptSegment
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Gipformer 1.5 INT8 using sherpa-onnx. All model files are APK assets;
 * this class contains no network or model-download code.
 */
class GipformerAsrEngine(context: Context) : AsrEngine {
    private val appContext = context.applicationContext
    private val recognizerMutex = Mutex()
    @Volatile private var recognizer: OfflineRecognizer? = null

    override val engineId: String = "gipformer-1.5"
    override val engineVersion: String = "68M-int8 / sherpa-onnx-2.0.4"
    override val capabilities = AsrCapabilities(
        segmentTimestamps = true,
        wordTimestamps = false,
        streaming = false,
        speakerLabels = false
    )

    override suspend fun transcribe(
        audio: java.io.InputStream,
        mimeType: String?,
        onProgress: (Float) -> Unit
    ): AsrResult = withContext(Dispatchers.IO) {
        recognizerMutex.withLock {
            val startedAt = System.nanoTime()
            val temporaryAudio = File.createTempFile("meetingnote-asr-", ".audio", appContext.cacheDir)
            try {
                onProgress(0.03f)
                audio.use { input ->
                    FileOutputStream(temporaryAudio).buffered().use { output ->
                        input.copyTo(output)
                    }
                }

                onProgress(0.08f)
                val decoded = AndroidAudioDecoder.decodeToMono16k(temporaryAudio)
                require(decoded.isNotEmpty()) { "Tệp âm thanh không có dữ liệu tiếng nói có thể giải mã." }
                onProgress(0.36f)

                val activeRecognizer = recognizer ?: createRecognizer().also { recognizer = it }
                // Lightweight local energy VAD: trim only long pauses (>= 5 s),
                // retain 350 ms context around speech, and keep original sample offsets.
                val speechRegions = LocalSilenceGate.findSpeechRegions(decoded, TARGET_SAMPLE_RATE)
                val chunkSize = CHUNK_SECONDS * TARGET_SAMPLE_RATE
                val workChunks = speechRegions.flatMap { region ->
                    buildList {
                        var cursor = region.first
                        while (cursor < region.last) {
                            val end = minOf(cursor + chunkSize, region.last)
                            add(cursor until end)
                            cursor = end
                        }
                    }
                }
                val segments = ArrayList<TranscriptSegment>(workChunks.size)
                val totalChunks = workChunks.size.coerceAtLeast(1)

                workChunks.forEachIndexed { chunkIndex, range ->
                    val chunk = decoded.copyOfRange(range.first, range.last)
                    val stream = activeRecognizer.createStream()
                    try {
                        stream.acceptWaveform(chunk, TARGET_SAMPLE_RATE)
                        activeRecognizer.decode(stream)
                        val text = activeRecognizer.getResult(stream).text.trim()
                        if (text.isNotEmpty()) {
                            segments += TranscriptSegment(
                                startMs = range.first * 1000L / TARGET_SAMPLE_RATE,
                                endMs = range.last * 1000L / TARGET_SAMPLE_RATE,
                                text = text
                            )
                        }
                    } finally {
                        stream.release()
                    }
                    onProgress(0.36f + 0.62f * (chunkIndex + 1).toFloat() / totalChunks)
                }

                AsrResult(
                    segments = segments,
                    processingTimeMs = (System.nanoTime() - startedAt) / 1_000_000L,
                    engineId = engineId,
                    engineVersion = engineVersion
                )
            } finally {
                temporaryAudio.delete()
            }
        }
    }

    private fun createRecognizer(): OfflineRecognizer {
        val model = OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = "gipformer/encoder.int8.onnx",
                decoder = "gipformer/decoder.int8.onnx",
                joiner = "gipformer/joiner.int8.onnx"
            ),
            tokens = "gipformer/tokens.txt",
            numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2)),
            modelType = "transducer"
        )
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = TARGET_SAMPLE_RATE, featureDim = 80),
            modelConfig = model,
            decodingMethod = "modified_beam_search",
            maxActivePaths = 4
        )
        return OfflineRecognizer(assetManager = appContext.assets, config = config)
    }

    private companion object {
        const val TARGET_SAMPLE_RATE = 16_000
        const val CHUNK_SECONDS = 10
    }
}

/**
 * Conservative amplitude-based silence gate. It does not remove short pauses:
 * only gaps of at least 5 seconds split regions. A short pad protects speech
 * consonants at the edges. This is intentionally a lightweight VAD baseline,
 * not a neural speech classifier.
 */
private object LocalSilenceGate {
    private const val FRAME_MS = 20
    private const val MIN_SILENCE_MS = 5_000
    private const val PADDING_MS = 350

    fun findSpeechRegions(samples: FloatArray, sampleRate: Int): List<IntRange> {
        if (samples.isEmpty()) return emptyList()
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
            kotlin.math.sqrt(energy / (end - start).coerceAtLeast(1))
        }
        val sorted = rms.sorted()
        val noiseFloorIndex = (sorted.size * 0.20).toInt().coerceIn(0, sorted.lastIndex)
        val noiseFloor = sorted[noiseFloorIndex]
        val peak = sorted.lastOrNull() ?: 0.0
        val threshold = maxOf(0.0035, noiseFloor * 1.8, peak * 0.025)
        val active = BooleanArray(frameCount) { rms[it] >= threshold }
        val raw = ArrayList<Pair<Int, Int>>()
        var index = 0
        while (index < frameCount) {
            if (!active[index]) {
                index++
                continue
            }
            val start = index
            while (index < frameCount && active[index]) index++
            raw += start to index
        }
        if (raw.isEmpty()) return listOf(0 until samples.size)

        val merged = ArrayList<Pair<Int, Int>>()
        var current = raw.first()
        for (next in raw.drop(1)) {
            val gapFrames = next.first - current.second
            if (gapFrames * FRAME_MS < MIN_SILENCE_MS) {
                current = current.first to next.second
            } else {
                merged += current
                current = next
            }
        }
        merged += current

        val padding = sampleRate * PADDING_MS / 1000
        return merged.map { (startFrame, endFrame) ->
            val start = (startFrame * frameSize - padding).coerceAtLeast(0)
            val end = (endFrame * frameSize + padding).coerceAtMost(samples.size)
            start until end
        }.filter { it.last > it.first }
    }
}

/**
 * Uses Android's local MediaExtractor/MediaCodec decoder, then streams PCM
 * frames through a small linear resampler. No external audio service/library.
 */
private object AndroidAudioDecoder {
    fun decodeToMono16k(file: File): FloatArray {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var decoderStarted = false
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
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            val resampler = StreamingMonoResampler(sampleRate, TARGET_RATE)
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false

            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                            ?: error("Không lấy được input buffer của bộ giải mã.")
                        inputBuffer.clear()
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(
                                inputIndex, 0, sampleSize, extractor.sampleTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)) {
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
                            val data = outputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                            data.position(info.offset)
                            data.limit(info.offset + info.size)
                            resampler.consume(
                                data.slice().order(ByteOrder.LITTLE_ENDIAN),
                                channelCount,
                                pcmEncoding
                            )
                        }
                        outputEnded = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            val samples = resampler.toArray()
            require(samples.isNotEmpty()) { "Không giải mã được dữ liệu PCM từ tệp âm thanh." }
            return samples
        } finally {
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
    private val outputRate: Int
) {
    private val output = FloatArrayBuilder()
    private val step = inputRate.toDouble() / outputRate.toDouble()
    private var sourceIndex = 0L
    private var previousSample: Float? = null
    private var nextOutputPosition = 0.0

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
            output.add(sample)
            nextOutputPosition = step
            sourceIndex = 1L
            return
        }

        val currentIndex = sourceIndex.toDouble()
        while (nextOutputPosition <= currentIndex) {
            val fraction = (nextOutputPosition - (currentIndex - 1.0)).coerceIn(0.0, 1.0)
            output.add((previous + (sample - previous) * fraction.toFloat()).coerceIn(-1f, 1f))
            nextOutputPosition += step
        }
        previousSample = sample
        sourceIndex++
    }

    fun toArray(): FloatArray = output.toArray()
}

private class FloatArrayBuilder {
    private var values = FloatArray(16_384)
    private var count = 0

    fun add(value: Float) {
        if (count == values.size) values = values.copyOf(values.size * 2)
        values[count++] = value
    }

    fun toArray(): FloatArray = values.copyOf(count)
}
