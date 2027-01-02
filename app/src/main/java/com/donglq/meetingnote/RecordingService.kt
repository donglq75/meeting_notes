package com.donglq.meetingnote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.content.pm.ServiceInfo
import java.io.File

/**
 * Keeps microphone capture alive while the Activity is backgrounded.
 * The recorder is held by this service process, not by MainActivity.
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

    override fun onDestroy() {
        // Do not stop capture because an Activity was recreated or detached.
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "MeetingNote recording", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Hiển thị khi MeetingNote đang ghi âm cuộc họp"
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
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MeetingNote đang ghi âm")
            .setContentText("Âm thanh được lưu trên điện thoại")
            .setOngoing(true)
            .setContentIntent(openApp)
            .build()
    }

    companion object {
        const val ACTION_START = "com.donglq.meetingnote.action.START"
        private const val CHANNEL_ID = "meetingnote_recording"
        private const val NOTIFICATION_ID = 9041

        @Volatile private var recorder: MediaRecorder? = null
        @Volatile private var activeOutput: File? = null
        @Volatile private var paused: Boolean = false

        fun currentRecordingFile(): File? = activeOutput?.takeIf { it.exists() }
        fun isRecordingActive(): Boolean = recorder != null && !paused
        fun isRecordingPaused(): Boolean = recorder != null && paused

        @Synchronized
        fun startRecorder(output: File) {
            check(recorder == null) { "Đang có phiên ghi âm khác." }
            val created = if (Build.VERSION.SDK_INT >= 31) MediaRecorder() else MediaRecorder()
            try {
                created.setAudioSource(MediaRecorder.AudioSource.MIC)
                created.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                created.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                created.setAudioEncodingBitRate(128000)
                created.setAudioSamplingRate(44100)
                created.setOutputFile(output.absolutePath)
                created.prepare()
                created.start()
                recorder = created
                activeOutput = output
                paused = false
            } catch (error: Exception) {
                runCatching { created.release() }
                output.delete()
                throw error
            }
        }

        @Synchronized
        fun pauseRecorder(): Boolean = runCatching {
            val active = recorder ?: return false
            active.pause()
            paused = true
            true
        }.getOrDefault(false)

        @Synchronized
        fun resumeRecorder(): Boolean = runCatching {
            val active = recorder ?: return false
            active.resume()
            paused = false
            true
        }.getOrDefault(false)

        @Synchronized
        fun stopRecorder(): File? {
            val active = recorder ?: return null
            val output = activeOutput
            return try {
                active.stop()
                output
            } catch (_: RuntimeException) {
                null
            } finally {
                runCatching { active.reset() }
                runCatching { active.release() }
                recorder = null
                activeOutput = null
                paused = false
            }
        }
    }
}
