package com.donglq.meetingnote

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Persistent, privacy-safe app activity journal.
 *
 * Only operational metadata is accepted. Audio, transcript text, meeting titles,
 * OAuth tokens and Vault keys must never be passed to this logger.
 */
internal object ActivityLog {
    private const val TAG = "MnoteActivity"
    private const val MAX_BYTES = 512 * 1024L
    private const val KEEP_LINES_ON_ROTATE = 700
    private const val DEFAULT_LINES = 900
    private val lock = Any()
    // Keep only diagnostics generated during the current app process session.
    private var sessionStarted = false

    fun beginSession(context: Context, isNewSession: Boolean) {
        synchronized(lock) {
            // A fresh app launch starts a new diagnostic session. Activity recreation
            // (rotation/process restoration) keeps the current session intact.
            if (sessionStarted && !isNewSession) return
            val file = logFile(context)
            file.parentFile?.mkdirs()
            if (isNewSession || !file.exists()) {
                file.writeText("", Charsets.UTF_8)
            }
            sessionStarted = true
        }
    }
    private val allowedDetailKeys = setOf(
        "page", "source", "fileExt", "mimeType", "uriScheme", "bytes",
        "durationMs", "elapsedMs", "segmentCount", "textChars", "noteCount",
        "highlightCount", "hasWorkspace", "model", "progressStage", "errorType",
        "recordingState", "resultCount", "importedCount", "failedCount", "conflictCount", "uploadedCount", "unchangedCount", "workspaceBytes", "workspaceItems",
        "timedNoteCount", "reviewNoteCount", "segmentAnnotationCount", "highlightCount", "changed",
        "eventCount", "journalEvents", "windowShiftRatio", "embeddingLimitPerSpeaker", "speakerCount", "speakerIds", "turnCount", "labelledSegments", "unlabelledSegments", "segmentIndex", "startMs", "endMs", "bestSpeakerId", "bestOverlapMs", "secondOverlapMs", "coveragePercent", "alignmentReason", "clusterDurationMs", "averageConfidencePercent", "speakerTurnCount", "turnIndex", "speakerId", "confidencePercent",
        // Long-meeting diarization diagnostics. These were emitted by #1270 but
        // silently dropped here because the activity journal uses an explicit allowlist.
        "summary", "windowIndex", "windowCount", "windowStartMs", "windowEndMs",
        "nativeTurnCount", "localSpeakerCount", "globalSpeakerCount", "keptTurnCount",
        "unembeddedLocalSpeakerCount", "nativeSpeakerCount", "nativeInvalidSpeakerCount",
        "nativeConfidenceBuckets", "diarizerProcessDurationMs", "nativeDurationMs",
        "embeddingDurationMs", "embeddingSampleCount", "freeHeapBytes",
        "windowFloatArrayBytes", "windowPcmBufferBytes", "reserveBytes"
    )

    fun newOperationId(): String = UUID.randomUUID().toString().take(8)

    fun record(
        context: Context,
        area: String,
        action: String,
        outcome: String = "OK",
        operationId: String? = null,
        details: Map<String, Any?> = emptyMap(),
        error: Throwable? = null
    ) {
        runCatching {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val safeDetails = details.entries
                .filter { it.key in allowedDetailKeys && it.value != null }
                .sortedBy { it.key }
                .joinToString(" ") { (key, value) ->
                    // The reconciliation summary is a compact, numeric-only string.
                    // Keep it intact so the threshold experiment counters remain useful.
                    "$key=${safeValue(value, maxChars = if (key == "summary") 700 else 100)}"
                }
            val errorType = error?.javaClass?.simpleName
            val suffix = buildString {
                if (!operationId.isNullOrBlank()) append(" op=").append(operationId)
                if (safeDetails.isNotBlank()) append(" ").append(safeDetails)
                if (!errorType.isNullOrBlank()) append(" errorType=").append(safeValue(errorType))
            }
            val line = "$timestamp | ${safeValue(outcome)} | ${safeValue(area)} | ${safeValue(action)}$suffix"
            synchronized(lock) {
                val file = logFile(context)
                file.parentFile?.mkdirs()
                if (file.exists() && file.length() > MAX_BYTES) {
                    val retained = file.readLines(Charsets.UTF_8).takeLast(KEEP_LINES_ON_ROTATE)
                    file.writeText(retained.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
                }
                file.appendText(line + "\n", Charsets.UTF_8)
            }
            when (outcome.uppercase(Locale.US)) {
                "ERROR", "FAIL", "FAILED" -> Log.e(TAG, line)
                "WARN", "WARNING" -> Log.w(TAG, line)
                else -> Log.i(TAG, line)
            }
        }
        // Logging is deliberately best-effort and must never break recording, ASR or saving.
    }

    fun readRecent(context: Context, limit: Int = DEFAULT_LINES): List<String> = runCatching {
        synchronized(lock) {
            val file = logFile(context)
            if (!file.exists()) emptyList() else file.readLines(Charsets.UTF_8).takeLast(limit)
        }
    }.getOrDefault(emptyList())

    private fun logFile(context: Context): File =
        File(File(context.filesDir, "diagnostics"), "activity.log")

    private fun safeValue(value: Any?, maxChars: Int = 100): String {
        val raw = value?.toString().orEmpty()
        return raw.replace(Regex("[\\r\\n\\t|]"), " ")
            .replace(Regex("(?i)bearer\\s+[^ ]+"), "Bearer [redacted]")
            .take(maxChars.coerceIn(1, 700))
    }
}

@Composable
internal fun ActivityLogPanel(context: Context) {
    val clipboard = LocalClipboardManager.current
    var entries by remember { mutableStateOf(ActivityLog.readRecent(context)) }
    val scroll = rememberScrollState()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("NHẬT KÝ HOẠT ĐỘNG", style = MaterialTheme.typography.titleMedium)
                Text("${entries.size} dòng", style = MaterialTheme.typography.labelSmall)
            }
            Text(
                "Log chỉ chứa trạng thái và metadata kỹ thuật; không ghi âm thanh, nội dung transcript, token hay khóa Vault.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { entries = ActivityLog.readRecent(context) }) { Text("Làm mới") }
                TextButton(
                    onClick = { clipboard.setText(AnnotatedString(entries.joinToString("\n"))) },
                    enabled = entries.isNotEmpty()
                ) { Text("Sao chép toàn bộ") }
            }
            SelectionContainer {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 520.dp).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (entries.isEmpty()) {
                        Text("Chưa có hoạt động được ghi nhận.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        // Render in file order so the screen and copied text match.
                        entries.forEach { line ->
                            Text(
                                line,
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    line.contains("| ERROR |") || line.contains("| FAIL") -> MaterialTheme.colorScheme.error
                                    line.contains("| WARN") -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
