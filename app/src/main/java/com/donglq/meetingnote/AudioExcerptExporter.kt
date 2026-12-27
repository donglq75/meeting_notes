package com.donglq.meetingnote

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.FileInputStream

internal data class AudioExcerptRange(val startMs: Long, val endMs: Long)

/**
 * Builds a local M4A by copying AAC frames from selected source ranges.
 * The original recording is never modified. Requires an AAC audio track.
 */
internal fun createAudioExcerpt(
    context: Context,
    source: Uri,
    output: Uri,
    requestedRanges: List<AudioExcerptRange>
) {
    val ranges = requestedRanges
        .filter { it.startMs >= 0L && it.endMs > it.startMs }
        .sortedBy { it.startMs }
    require(ranges.isNotEmpty()) { "Chưa có đoạn âm thanh nào được chọn." }

    val temporary = File.createTempFile("meetingnote-excerpt-", ".m4a", context.cacheDir)
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    try {
        extractor.setDataSource(context, source, null)
        var audioTrack = -1
        var audioFormat: MediaFormat? = null
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/")) {
                audioTrack = index
                audioFormat = format
                break
            }
        }
        require(audioTrack >= 0 && audioFormat != null) { "Không tìm thấy track âm thanh." }
        val selectedFormat = audioFormat ?: error("Không đọc được định dạng track âm thanh.")
        val mime = selectedFormat.getString(MediaFormat.KEY_MIME).orEmpty()
        require(mime == "audio/mp4a-latm") {
            "Bản rút gọn hiện hỗ trợ track AAC/M4A. Hãy dùng bản ghi M4A của MeetingNote."
        }

        extractor.selectTrack(audioTrack)
        val maxInput = runCatching { selectedFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }
            .getOrDefault(256 * 1024).coerceIn(64 * 1024, 4 * 1024 * 1024)
        val buffer = java.nio.ByteBuffer.allocateDirect(maxInput)
        val sampleRate = runCatching { selectedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44100)
        val frameDurationUs = (1024L * 1_000_000L / sampleRate.coerceAtLeast(1)).coerceAtLeast(1L)

        val activeMuxer = MediaMuxer(temporary.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = activeMuxer
        val outputTrack = activeMuxer.addTrack(selectedFormat)
        activeMuxer.start()
        muxerStarted = true
        var outputCursorUs = 0L
        var totalSamplesWritten = 0

        ranges.forEach { range ->
            extractor.seekTo(range.startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var firstSourcePts = -1L
            var lastOutputPts = outputCursorUs
            while (true) {
                val sourcePts = extractor.sampleTime
                if (sourcePts < 0L || sourcePts >= range.endMs * 1000L) break
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                if (firstSourcePts < 0L) firstSourcePts = sourcePts
                buffer.position(0)
                buffer.limit(size)
                val info = android.media.MediaCodec.BufferInfo().apply {
                    offset = 0
                    this.size = size
                    presentationTimeUs = outputCursorUs + (sourcePts - firstSourcePts).coerceAtLeast(0L)
                    flags = extractor.sampleFlags
                }
                activeMuxer.writeSampleData(outputTrack, buffer, info)
                totalSamplesWritten++
                lastOutputPts = info.presentationTimeUs
                extractor.advance()
            }
            if (firstSourcePts >= 0L) outputCursorUs = lastOutputPts + frameDurationUs
        }
        require(totalSamplesWritten > 0) { "Không tìm thấy dữ liệu âm thanh trong các khoảng thời gian đã chọn." }
        activeMuxer.stop()
        muxerStarted = false
        activeMuxer.release()
        muxer = null

        context.contentResolver.openOutputStream(output, "w")?.use { destination ->
            FileInputStream(temporary).use { input -> input.copyTo(destination) }
            destination.flush()
        } ?: error("Không mở được vị trí lưu file audio.")
    } finally {
        if (muxerStarted) runCatching { muxer?.stop() }
        runCatching { muxer?.release() }
        runCatching { extractor.release() }
        temporary.delete()
    }
}
