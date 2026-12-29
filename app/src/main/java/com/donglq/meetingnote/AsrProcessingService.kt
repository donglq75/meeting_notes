package com.donglq.meetingnote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import kotlin.math.roundToInt

/**
 * Makes user-initiated offline ASR visible and gives its process foreground importance.
 * Native inference remains process-bound; durable crash-resume checkpoints are not claimed here.
 */
class AsrProcessingService : Service() {
    private lateinit var notifications: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Nhận dạng âm thanh", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Tiến độ xử lý ASR và phân biệt người nói ngoại tuyến"
                    setShowBadge(false)
                }
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isRunning = false
                getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, false).apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            ACTION_UPDATE -> {
                val progress = intent.getFloatExtra(EXTRA_PROGRESS, 0f).coerceIn(0f, 1f)
                val message = "Đang nhận dạng và phân biệt người nói · ${(progress * 100f).roundToInt()}%"
                persistState(true, progress, message)
                notifications.notify(NOTIFICATION_ID, buildNotification(message))
            }
            else -> {
                isRunning = true
                persistState(true, 0f, "Đang chuẩn bị nhận dạng offline…")
                startForeground(NOTIFICATION_ID, buildNotification("Đang chuẩn bị nhận dạng offline…"))
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, false).apply()
        notifications.cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun persistState(active: Boolean, progress: Float, message: String) {
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, active)
            .putFloat(KEY_PROGRESS, progress)
            .putString(KEY_MESSAGE, message)
            .apply()
    }

    private fun buildNotification(message: String): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Mnote · Xử lý âm thanh")
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, (getSharedPreferences(PREFERENCES, MODE_PRIVATE)
                .getFloat(KEY_PROGRESS, 0f) * 100f).roundToInt(), false)
            .build()

    companion object {
        const val PREFERENCES = "mnote_asr_processing"
        const val KEY_ACTIVE = "active"
        const val KEY_PROGRESS = "progress"
        const val KEY_MESSAGE = "message"

        private const val CHANNEL_ID = "mnote_asr_processing"
        private const val NOTIFICATION_ID = 7301
        private const val ACTION_START = "com.donglq.meetingnote.asr.START"
        private const val ACTION_UPDATE = "com.donglq.meetingnote.asr.UPDATE"
        private const val ACTION_STOP = "com.donglq.meetingnote.asr.STOP"
        private const val EXTRA_PROGRESS = "progress"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, AsrProcessingService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun update(context: Context, progress: Float) {
            context.startService(
                Intent(context, AsrProcessingService::class.java)
                    .setAction(ACTION_UPDATE)
                    .putExtra(EXTRA_PROGRESS, progress)
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, AsrProcessingService::class.java).setAction(ACTION_STOP))
        }
    }
}
