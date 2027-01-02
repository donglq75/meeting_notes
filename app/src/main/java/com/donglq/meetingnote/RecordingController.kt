package com.donglq.meetingnote

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Owns the Activity-facing recording workflow.
 *
 * Audio capture itself remains in [RecordingService], which is the durable
 * foreground-service owner. This controller only coordinates UI requests,
 * output selection, and operational logging.
 */
internal class RecordingController(private val context: Context) {
    private var activeRecording: File? = null

    fun startRecording(): String? {
        return try {
            val directory = File(context.filesDir, "recordings").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val output = File(directory, "MeetingNote_" + stamp + ".m4a")
            context.startForegroundService(
                Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_START)
            )
            RecordingService.startRecorder(output)
            activeRecording = output
            ActivityLog.record(context.applicationContext, "RECORDING", "started", details = mapOf("fileExt" to "m4a"))
            null
        } catch (error: Exception) {
            RecordingService.stopRecorder()
            activeRecording = null
            ActivityLog.record(context.applicationContext, "RECORDING", "start_failed", "ERROR", error = error)
            error.message ?: "Không thể bắt đầu ghi âm. Hãy kiểm tra quyền micro."
        }
    }

    fun pauseRecording(): Boolean {
        val paused = RecordingService.pauseRecorder()
        ActivityLog.record(context.applicationContext, "RECORDING", "pause", if (paused) "OK" else "ERROR")
        return paused
    }

    fun resumeRecording(): Boolean {
        val resumed = RecordingService.resumeRecorder()
        ActivityLog.record(context.applicationContext, "RECORDING", "resume", if (resumed) "OK" else "ERROR")
        return resumed
    }

    fun activeRecordingSelection(): AudioSelection? {
        val output = activeRecording ?: RecordingService.currentRecordingFile() ?: return null
        activeRecording = output
        return AudioSelection(Uri.fromFile(output), output.name, output.length())
    }

    suspend fun stopRecording(): AudioSelection? {
        val output = activeRecording
        val stopped = withContext(Dispatchers.IO) { RecordingService.stopRecorder() }
        activeRecording = null
        context.stopService(Intent(context, RecordingService::class.java))
        val file = stopped ?: output
        val readyFile = file?.takeIf { it.exists() && it.length() > 0L }
        val selection = when {
            readyFile != null -> AudioSelection(Uri.fromFile(readyFile), readyFile.name, readyFile.length())
            file != null && RecordingService.currentPcmFile() != null ->
                AudioSelection(Uri.fromFile(file), file.name, null)
            else -> null
        }
        ActivityLog.record(
            context.applicationContext, "RECORDING", "stopped",
            if (selection != null) "OK" else "WARN",
            details = mapOf(
                "bytes" to (selection?.sizeBytes ?: 0L),
                "pcmBytes" to RecordingService.capturedPcmBytes()
            )
        )
        return selection
    }
}
