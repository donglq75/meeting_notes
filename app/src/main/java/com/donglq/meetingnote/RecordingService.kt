package com.donglq.meetingnote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground microphone capture backed by a durable 16 kHz mono PCM spool.
 * AAC/M4A is muxed locally when recording stops. The PCM spool is also the
 * source for incremental on-device ASR while the meeting is still running.
 */
class RecordingService : Service() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Mnote recording", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Hiển thị khi Mnote đang ghi âm cuộc họp"
                }
            )
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder.setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Mnote đang ghi âm")
            .setContentText("Âm thanh được lưu trên điện thoại")
            .setOngoing(true).setContentIntent(openApp).build()
    }

    companion object {
        const val ACTION_START = "com.donglq.meetingnote.action.START"
        private const val CHANNEL_ID = "meetingnote_recording"
        private const val NOTIFICATION_ID = 9041
        private const val SAMPLE_RATE = 16_000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val PCM_ENCODING = AudioFormat.ENCODING_PCM_16BIT

        @Volatile private var recorder: AudioRecord? = null
        @Volatile private var activeOutput: File? = null
        @Volatile private var pcmSpool: File? = null
        @Volatile private var completedPcmSpool: File? = null
        @Volatile private var captureThread: Thread? = null
        @Volatile private var paused = false
        @Volatile private var stopping = false
        @Volatile private var capturedBytes = 0L
        @Volatile private var committedBytes = 0L
        private val captureLock = Any()
        private val stopRequested = AtomicBoolean(false)

        fun currentRecordingFile(): File? = activeOutput?.takeIf { it.exists() }
        fun currentPcmFile(): File? = (pcmSpool ?: completedPcmSpool)?.takeIf { it.exists() }
        fun capturedPcmBytes(): Long = committedBytes
        fun readPcmChunk(offset: Long, maximumBytes: Int): ByteArray {
            val file = pcmSpool ?: completedPcmSpool ?: return ByteArray(0)
            val available = (committedBytes - offset).coerceAtLeast(0L).coerceAtMost(maximumBytes.toLong()).toInt()
            if (available <= 0) return ByteArray(0)
            return runCatching {
                java.io.RandomAccessFile(file, "r").use { input ->
                    input.seek(offset)
                    ByteArray(available).also { input.readFully(it) }
                }
            }.getOrDefault(ByteArray(0))
        }
        fun releasePcmSpool() { completedPcmSpool?.delete(); completedPcmSpool = null }
        fun isRecordingActive(): Boolean = recorder != null && !paused && !stopping
        fun isRecordingPaused(): Boolean = recorder != null && paused

        @Synchronized
        fun startRecorder(output: File) {
            check(recorder == null) { "Đang có phiên ghi âm khác." }
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, PCM_ENCODING)
            require(minimum > 0) { "Thiết bị không hỗ trợ thu âm PCM 16 kHz." }
            val audio = AudioRecord(
                MediaRecorder.AudioSource.MIC, SAMPLE_RATE, CHANNEL_CONFIG, PCM_ENCODING,
                maxOf(minimum * 2, SAMPLE_RATE * 2)
            )
            val spool = File(output.parentFile, output.nameWithoutExtension + ".pcm")
            try {
                require(audio.state == AudioRecord.STATE_INITIALIZED) { "Không khởi tạo được bộ thu âm." }
                spool.parentFile?.mkdirs()
                FileOutputStream(spool, false).use { it.fd.sync() }
                audio.startRecording()
                check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "Thiết bị chưa bắt đầu thu âm."
                }
                recorder = audio
                activeOutput = output
                pcmSpool = spool
                completedPcmSpool?.delete()
                completedPcmSpool = null
                capturedBytes = 0L
                committedBytes = 0L
                paused = false
                stopping = false
                stopRequested.set(false)
                captureThread = Thread({ captureLoop(audio, spool) }, "Mnote-PcmCapture").apply {
                    isDaemon = true
                    start()
                }
            } catch (error: Exception) {
                runCatching { audio.release() }
                spool.delete()
                throw error
            }
        }

        private fun captureLoop(audio: AudioRecord, spool: File) {
            val buffer = ByteArray(8_192)
            try {
                BufferedOutputStream(FileOutputStream(spool, true), 64 * 1024).use { output ->
                    while (!stopRequested.get()) {
                        if (paused) {
                            output.flush()
                            committedBytes = capturedBytes
                            try { Thread.sleep(30) } catch (_: InterruptedException) { }
                            continue
                        }
                        val count = audio.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                        if (count > 0) {
                            output.write(buffer, 0, count)
                            capturedBytes += count
                            // Flush periodically so live ASR can safely read only committed bytes.
                            if (capturedBytes % (SAMPLE_RATE * 2L * 2L) < count) {
                                output.flush()
                                committedBytes = capturedBytes
                            }
                        } else if (count != AudioRecord.ERROR_INVALID_OPERATION &&
                            count != AudioRecord.ERROR_BAD_VALUE && !stopRequested.get()) {
                            try { Thread.sleep(20) } catch (_: InterruptedException) { }
                        }
                    }
                    output.flush()
                    committedBytes = capturedBytes
                }
            } catch (_: Exception) {
                // The final byte count and file length are checked by stopRecorder().
            }
        }

        @Synchronized
        fun pauseRecorder(): Boolean = runCatching {
            val active = recorder ?: return false
            if (paused) return true
            paused = true
            if (active.recordingState == AudioRecord.RECORDSTATE_RECORDING) active.stop()
            true
        }.getOrDefault(false)

        @Synchronized
        fun resumeRecorder(): Boolean = runCatching {
            val active = recorder ?: return false
            if (!paused) return true
            active.startRecording()
            check(active.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            paused = false
            true
        }.getOrDefault(false)

        fun stopRecorder(): File? {
            val audio: AudioRecord
            val output: File
            val spool: File
            val thread: Thread?
            synchronized(this) {
                audio = recorder ?: return null
                output = activeOutput ?: return null
                spool = pcmSpool ?: return null
                stopping = true
                paused = true
                stopRequested.set(true)
                runCatching { if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() }
                thread = captureThread
            }
            thread?.interrupt()
            runCatching { thread?.join(5_000) }
            synchronized(this) {
                runCatching { audio.release() }
                recorder = null
                captureThread = null
                activeOutput = null
                pcmSpool = null
                completedPcmSpool = spool
                paused = false
                stopping = false
            }
            return try {
                if (!spool.isFile || spool.length() < 2L) return null
                encodePcmToM4a(spool, output)
                output.takeIf { it.isFile && it.length() > 1_024L }
            } catch (_: Exception) {
                output.delete()
                null
            } finally {
                // Keep the committed PCM until the live-ASR tail has been consumed.
                // If encoding failed, it is also the recoverable source recording.
            }
        }

        private fun encodePcmToM4a(pcm: File, output: File) {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerStarted = false
            var trackIndex = -1
            var inputDone = false
            var outputDone = false
            var samplesQueued = 0L
            val info = MediaCodec.BufferInfo()
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                java.io.FileInputStream(pcm).use { input ->
                    val bytes = ByteArray(8_192)
                    while (!outputDone) {
                        if (!inputDone) {
                            val inputIndex = encoder.dequeueInputBuffer(10_000)
                            if (inputIndex >= 0) {
                                val inputBuffer = encoder.getInputBuffer(inputIndex)!!
                                inputBuffer.clear()
                                val read = input.read(bytes, 0, minOf(bytes.size, inputBuffer.remaining()))
                                if (read <= 0) {
                                    encoder.queueInputBuffer(inputIndex, 0, 0,
                                        samplesQueued * 1_000_000L / SAMPLE_RATE,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    inputBuffer.put(bytes, 0, read)
                                    val completeBytes = read - (read % 2)
                                    encoder.queueInputBuffer(inputIndex, 0, completeBytes,
                                        samplesQueued * 1_000_000L / SAMPLE_RATE, 0)
                                    samplesQueued += completeBytes / 2
                                }
                            }
                        }
                        val outputIndex = encoder.dequeueOutputBuffer(info, 10_000)
                        when {
                            outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                check(!muxerStarted) { "Định dạng AAC thay đổi nhiều lần." }
                                trackIndex = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                            outputIndex >= 0 -> {
                                val encoded = encoder.getOutputBuffer(outputIndex)!!
                                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                                if (info.size > 0) {
                                    check(muxerStarted) { "Bộ mã hóa chưa sẵn sàng." }
                                    encoded.position(info.offset)
                                    encoded.limit(info.offset + info.size)
                                    muxer.writeSampleData(trackIndex, encoded, info)
                                }
                                outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                                encoder.releaseOutputBuffer(outputIndex, false)
                            }
                        }
                    }
                }
                check(muxerStarted) { "Không tạo được luồng âm thanh AAC." }
            } finally {
                runCatching { encoder.stop() }
                runCatching { encoder.release() }
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }
    }
}
