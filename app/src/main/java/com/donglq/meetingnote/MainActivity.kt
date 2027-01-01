package com.donglq.meetingnote

import android.content.Intent
import android.media.MediaRecorder
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkOut
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.withStyle
import com.donglq.meetingnote.asr.GipformerAsrEngine
import com.donglq.meetingnote.asr.AsrLearningStore
import com.donglq.meetingnote.asr.SpeakerProfileStore
import com.donglq.meetingnote.security.LocalVaultStore
import com.donglq.meetingnote.sync.auth.OneDriveAuthManager
import com.donglq.meetingnote.sync.provider.OneDriveGraphStorageProvider
import com.donglq.meetingnote.sync.VaultSessionSync
import com.donglq.meetingnote.sync.VaultOperationCoordinator
import com.donglq.meetingnote.core.asr.TranscriptSegment
import com.donglq.meetingnote.core.asr.groupConsecutiveSpeakerSegments
import com.donglq.meetingnote.core.asr.reassignSpeakerSegments
import com.donglq.meetingnote.core.asr.splitTranscriptSegmentIntoUtterances
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.net.InetAddress
import java.net.URL
import java.net.HttpURLConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private object AsrProcessScope {
    // Process lifetime, not Activity/Compose lifetime: Activity recreation must not cancel ASR.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}

private data class MarkupUndoSnapshot(
    val highlights: List<TranscriptHighlight>,
    val importantContent: String,
    val deletedIds: Set<String>
)

class MainActivity : ComponentActivity() {
    private var activeRecording: File? = null
    private lateinit var oneDriveAuthManager: OneDriveAuthManager
    private val oneDriveStatus = androidx.compose.runtime.mutableStateOf("Đang khởi tạo đăng nhập Microsoft…")
    private val lastUserInteractionElapsed = androidx.compose.runtime.mutableStateOf(0L)
    private val activityForeground = AtomicBoolean(false)

    override fun onStart() {
        super.onStart()
        activityForeground.set(true)
        ActivityLog.record(applicationContext, "APP", "foreground")
    }

    override fun onStop() {
        activityForeground.set(false)
        ActivityLog.record(applicationContext, "APP", "background")
        super.onStop()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastUserInteractionElapsed.value = SystemClock.elapsedRealtime()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityLog.beginSession(applicationContext)
        ActivityLog.record(applicationContext, "APP", "created")
        oneDriveAuthManager = OneDriveAuthManager(applicationContext)
        oneDriveAuthManager.initialize { status -> runOnUiThread { oneDriveStatus.value = status } }
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MeetingNoteHome(
                        describeAudio = ::describeAudio,
                        startRecording = ::startRecording,
                        stopRecording = ::stopRecording,
                        activeRecordingSelection = ::activeRecordingSelection,
                        pauseRecording = ::pauseRecording,
                        resumeRecording = ::resumeRecording,
                        oneDriveStatus = oneDriveStatus.value,
                        lastUserInteractionElapsed = lastUserInteractionElapsed.value,
                        onConnectOneDrive = {
                            oneDriveAuthManager.signIn(this) { status ->
                                runOnUiThread { oneDriveStatus.value = status }
                                if (status.startsWith("Đã đăng nhập Microsoft thành công") || status.startsWith("Đã có tài khoản Microsoft đăng nhập")) {
                                    oneDriveAuthManager.acquireTokenSilently { tokenResult ->
                                        tokenResult.onSuccess { token ->
                                            CoroutineScope(Dispatchers.IO).launch {
                                                val connectionResult: Result<com.donglq.meetingnote.sync.provider.ObjectPage> = try {
                                                    // This probe only lists/creates the generic Vault folder.
                                                    // No meeting data, filenames, keys or ciphertext are uploaded here.
                                                    val provider = OneDriveGraphStorageProvider(accessToken = { token })
                                                    try {
                                                        Result.success(provider.listObjects(null))
                                                    } finally {
                                                        provider.close()
                                                    }
                                                } catch (error: Throwable) {
                                                    Result.failure(error)
                                                }
                                                runOnUiThread {
                                                    oneDriveStatus.value = connectionResult.fold(
                                                        onSuccess = { page ->
                                                            "Kết nối OneDrive thành công. Thư mục Vault đã sẵn sàng."
                                                        },
                                                        onFailure = { error ->
                                                            "Đăng nhập thành công nhưng kiểm tra OneDrive chưa xong: ${error.message ?: "Lỗi kết nối Graph."}"
                                                        }
                                                    )
                                                }
                                            }
                                        }.onFailure { error ->
                                            runOnUiThread {
                                                oneDriveStatus.value = "Đăng nhập thành công nhưng chưa lấy được token OneDrive: ${error.localizedMessage ?: "Bạn thử kết nối lại nhé."}"
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    ,
                        onImportRemoteSessions = ::importRemoteSessions,
                        onInspectVaultLinks = ::inspectVaultLinks,
                        onInspectVaultInventory = ::inspectVaultInventory,
                        onResetAllData = ::resetAllMeetingData,
                        onInspectVaultConflicts = ::inspectVaultConflicts,
                        onNetworkDiagnostic = ::runNetworkDiagnostic,
                        onAutoSyncCheck = ::checkAndRestoreRemoteUpdate,
                        onAutoSyncAll = ::autoSyncAllSessions,
                        onManualVaultSync = { onProgress, onComplete ->
                            autoSyncAllSessions(onProgress, onComplete, forceManual = true)
                        }
                    )
                }
            }
        }
    }

    /**
     * Full-catalog AutoSync pass. First import every remote-only session, then
     * publish every local session. VaultSessionSync keeps unchanged sessions as
     * no-ops and refuses to overwrite a newer remote revision.
     */
    private fun isAutoSyncEnabledNow(): Boolean =
        applicationContext.getSharedPreferences("meetingnote_sync", android.content.Context.MODE_PRIVATE)
            .getBoolean("auto_sync_enabled", false)

    private fun shouldContinueAutoSyncNow(): Boolean =
        com.donglq.meetingnote.sync.shouldRunAutoSync(
            enabled = isAutoSyncEnabledNow(),
            foreground = activityForeground.get()
        )

    private fun autoSyncAllSessions(
        onProgress: (String) -> Unit,
        onComplete: (Result<String>) -> Unit,
        forceManual: Boolean = false
    ) {
        // Manual runs bypass the Auto Sync preference but share its in-process gate.
        // Automatic sync must stop when the Activity leaves the foreground.
        // Explicit manual runs remain available even if lifecycle state changes.
        val shouldContinueSync = { forceManual || shouldContinueAutoSyncNow() }
        val syncOperationId = ActivityLog.newOperationId()
        if (!shouldContinueSync()) {
            ActivityLog.record(applicationContext, "SYNC", "skipped", "WARN", syncOperationId,
                details = mapOf("source" to if (forceManual) "manual" else "automatic"))
            onProgress("Tự đồng bộ đang tắt; bỏ qua lượt quét OneDrive.")
            onComplete(Result.success("Đã bỏ qua lượt đồng bộ vì Auto Sync đang tắt hoặc ứng dụng không ở nền trước."))
            return
        }
        onProgress("Đang yêu cầu quyền truy cập Microsoft / OneDrive…")
        if (!VaultOperationCoordinator.tryAcquireActivityGate()) {
            ActivityLog.record(applicationContext, "SYNC", "already_running", "WARN", syncOperationId)
            // A previous catalog pass is still running. Do not publish a fake
            // "sync result" every 30 seconds: that overwrites the useful status
            // of the in-flight pass and makes a long scan look permanently stuck.
            // The existing pass remains the sole owner of its completion callback.
            onProgress("Đang chờ lượt đồng bộ Vault trước hoàn tất; chưa khởi chạy lượt mới.")
            onComplete(Result.success("Đang có lượt đồng bộ khác; AutoSync sẽ thử lại sau chu kỳ tiếp theo."))
            return
        }

        ActivityLog.record(
            applicationContext, "SYNC", "started", operationId = syncOperationId,
            details = mapOf("source" to if (forceManual) "manual" else "automatic")
        )
        // MSAL callbacks are asynchronous and may never arrive (for example while
        // initialization is stalled). Never leave the process-wide AutoSync gate
        // locked indefinitely while waiting for a token.
        val mainHandler = Handler(Looper.getMainLooper())
        val tokenRequestResolved = AtomicBoolean(false)
        val tokenTimeout = Runnable {
            if (tokenRequestResolved.compareAndSet(false, true)) {
                VaultOperationCoordinator.releaseActivityGate()
                ActivityLog.record(applicationContext, "SYNC", "token_timeout", "ERROR", syncOperationId)
                onComplete(Result.failure(
                    IllegalStateException("MSAL không phản hồi yêu cầu token sau 45 giây. Khóa AutoSync đã được giải phóng; hãy kiểm tra kết nối OneDrive.")
                ))
            }
        }
        mainHandler.postDelayed(tokenTimeout, 45_000L)

        try {
            oneDriveAuthManager.acquireTokenSilently { tokenResult ->
                // Ignore a late callback after the timeout; it must not start a
                // second sync after the gate has already been released.
                if (!tokenRequestResolved.compareAndSet(false, true)) return@acquireTokenSilently
                mainHandler.removeCallbacks(tokenTimeout)

                tokenResult.onSuccess { token ->
                    ActivityLog.record(applicationContext, "SYNC", "token_ready", operationId = syncOperationId)
                    if (!shouldContinueSync()) {
                        VaultOperationCoordinator.releaseActivityGate()
                        onProgress("Tự đồng bộ đã được tắt trong lúc chờ token; không truy cập OneDrive.")
                        onComplete(Result.success("Đã dừng lượt đồng bộ vì Auto Sync đã tắt hoặc ứng dụng rời nền trước."))
                        return@onSuccess
                    }
                    runOnUiThread { onProgress("Đã lấy token. Đang đọc danh mục và tìm phiên mới trên OneDrive…") }
                    CoroutineScope(Dispatchers.IO).launch {
                        val result = runCatching {
                            if (!shouldContinueSync()) return@runCatching "Đã dừng đồng bộ vì Auto Sync đang tắt."
                            val sync = VaultSessionSync(
                                applicationContext, { oneDriveAuthManager.acquireTokenSilently() },
                                shouldContinueAutoSync = shouldContinueSync
                            ) { message ->
                                runOnUiThread { onProgress("Vault: $message") }
                            }
                            val imported = sync.importMissingRemoteSessions()
                            ActivityLog.record(
                                applicationContext, "SYNC", "remote_catalog_loaded", operationId = syncOperationId,
                                details = mapOf(
                                    "resultCount" to imported.remoteSessions,
                                    "importedCount" to imported.imported,
                                    "failedCount" to imported.failed,
                                    "conflictCount" to imported.conflicts
                                )
                            )
                            runOnUiThread { onProgress("Đã đọc danh mục OneDrive: ${imported.remoteSessions} phiên. Đang đối chiếu dữ liệu cục bộ…") }
                            if (!shouldContinueSync()) return@runCatching "Đã dừng sau bước kiểm tra Vault vì Auto Sync đã tắt."
                            val sessions = listSavedMeetingSessions(applicationContext)
                            var uploaded = 0
                            var unchanged = 0
                            var deleted = 0
                            var conflicts = imported.conflicts
                            var importFailed = imported.failed
                            var uploadFailed = 0
                            for ((index, session) in sessions.withIndex()) {
                                if (!shouldContinueSync()) {
                                    runOnUiThread { onProgress("Đã dừng trước khi xử lý phiên tiếp theo vì Auto Sync đã tắt.") }
                                    break
                                }
                                runOnUiThread { onProgress("Đang kiểm tra / tải phiên cục bộ ${index + 1}/${sessions.size} lên Vault…") }
                                val uri = Uri.parse(session.audioUri)
                                val audio = AudioSelection(uri, session.audioName, null)
                                val workspace = loadMeetingWorkspace(applicationContext, session.audioUri)
                                val transcript = loadTranscriptDraft(applicationContext, audio).orEmpty()
                                val uploadResult = runCatching {
                                    sync.upload(uri, session.audioName, workspace, transcript)
                                }
                                uploadResult.onSuccess { value ->
                                    when (value) {
                                        "unchanged", "linked-existing", "remote-already-current" -> unchanged++
                                        "deleted" -> deleted++
                                        else -> uploaded++
                                    }
                                }.onFailure { error ->
                    ActivityLog.record(applicationContext, "SYNC", "token_failed", "ERROR", syncOperationId, error = error)
                                    val message = error.localizedMessage
                                        ?.takeIf { it.isNotBlank() }
                                        ?: error.javaClass.simpleName
                                    if (message.contains("thiết bị khác", ignoreCase = true) ||
                                        message.contains("phiên bản Vault", ignoreCase = true) ||
                                        message.contains("không khớp nhánh OneDrive", ignoreCase = true) ||
                                        message.contains("transcript có các đoạn sửa khác nhau", ignoreCase = true)) {
                                        conflicts++
                                        runOnUiThread {
                                            onProgress("Xung đột khi xử lý phiên cục bộ ${index + 1}/${sessions.size}: $message")
                                        }
                                    } else {
                                        uploadFailed++
                                        runOnUiThread {
                                            onProgress(
                                                "Lỗi upload phiên cục bộ ${index + 1}/${sessions.size} " +
                                                    "(${error.javaClass.simpleName}): $message"
                                            )
                                        }
                                    }
                                }
                            }
                            runOnUiThread { onProgress("Đã xử lý các phiên cục bộ. Đang tổng hợp kết quả đồng bộ…") }
                            val localCount = listSavedMeetingSessions(applicationContext).size
                            val totalFailed = importFailed + uploadFailed
                            ActivityLog.record(
                                applicationContext, "SYNC", "completed", if (totalFailed > 0 || conflicts > 0) "WARN" else "OK", syncOperationId,
                                details = mapOf(
                                    "resultCount" to imported.remoteSessions,
                                    "importedCount" to imported.imported,
                                    "uploadedCount" to uploaded,
                                    "unchangedCount" to unchanged,
                                    "conflictCount" to conflicts,
                                    "importFailedCount" to importFailed,
                                    "uploadFailedCount" to uploadFailed,
                                    "failedCount" to totalFailed
                                )
                            )
                            "Đồng bộ Vault: đã quét ${imported.remoteSessions} phiên trên OneDrive; nhận ${imported.imported} phiên mới; đã có ${imported.alreadyPresent}; tải lên/cập nhật $uploaded; đã khớp $unchanged; bỏ qua do đã xóa $deleted; xung đột $conflicts; lỗi nhập/cập nhật từ cloud $importFailed; lỗi upload cục bộ $uploadFailed. Tổng phiên cục bộ: $localCount."
                        }
                        runOnUiThread {
                            try {
                                onComplete(result)
                            } finally {
                                VaultOperationCoordinator.releaseActivityGate()
                            }
                        }
                    }
                }.onFailure { error ->
                    runOnUiThread {
                        try {
                            onComplete(Result.failure(error))
                        } finally {
                            VaultOperationCoordinator.releaseActivityGate()
                        }
                    }
                }
            }
        } catch (error: Throwable) {
            mainHandler.removeCallbacks(tokenTimeout)
            ActivityLog.record(applicationContext, "SYNC", "start_failed", "ERROR", syncOperationId, error = error)
            if (tokenRequestResolved.compareAndSet(false, true)) {
                VaultOperationCoordinator.releaseActivityGate()
                runOnUiThread { onComplete(Result.failure(error)) }
            }
        }
    }


    private fun resetAllMeetingData(onComplete: (Result<String>) -> Unit) {
        oneDriveAuthManager.acquireTokenSilently { tokenResult ->
            tokenResult.onSuccess { token ->
                CoroutineScope(Dispatchers.IO).launch {
                    val result = runCatching {
                        val report = VaultSessionSync(applicationContext, { oneDriveAuthManager.acquireTokenSilently() }) { message ->
                            runOnUiThread { oneDriveStatus.value = message }
                        }.resetAllMeetingData()
                        "Đã reset xong: xóa ${report.remoteObjectsDeleted} object OneDrive, ${report.localFilesDeleted} nhóm tệp cục bộ. " +
                            if (report.exportedNotesDirectoryDeleted) "Đã xóa cả bản xuất Music/mnote." else "Không tìm thấy hoặc không có quyền thư mục Music/mnote; bản xuất ngoài app (nếu có) vẫn còn."
                    }
                    runOnUiThread {
                        onComplete(result)
                        if (result.isSuccess) recreate()
                    }
                }
            }.onFailure { error -> runOnUiThread { onComplete(Result.failure(error)) } }
        }
    }

    private fun inspectVaultInventory(onComplete: (Result<com.donglq.meetingnote.sync.VaultInventoryReport>) -> Unit) {
        oneDriveAuthManager.acquireTokenSilently { tokenResult ->
            tokenResult.onSuccess { token ->
                CoroutineScope(Dispatchers.IO).launch {
                    val result = runCatching {
                        VaultSessionSync(applicationContext, { oneDriveAuthManager.acquireTokenSilently() }) { message ->
                            runOnUiThread { oneDriveStatus.value = message }
                        }.inspectVaultInventory()
                    }
                    runOnUiThread { onComplete(result) }
                }
            }.onFailure { error -> runOnUiThread { onComplete(Result.failure(error)) } }
        }
    }

    private fun inspectVaultLinks(onComplete: (Result<List<com.donglq.meetingnote.sync.VaultLinkGroup>>) -> Unit) {
        oneDriveAuthManager.acquireTokenSilently { tokenResult ->
            tokenResult.onSuccess { token ->
                CoroutineScope(Dispatchers.IO).launch {
                    val result = runCatching {
                        VaultSessionSync(applicationContext, { oneDriveAuthManager.acquireTokenSilently() }).inspectVaultLinks()
                    }
                    runOnUiThread { onComplete(result) }
                }
            }.onFailure { error -> runOnUiThread { onComplete(Result.failure(error)) } }
        }
    }

    private fun inspectVaultConflicts(onComplete: (Result<List<com.donglq.meetingnote.sync.VaultConflictReport>>) -> Unit) {
        oneDriveAuthManager.acquireTokenSilently { tokenResult ->
            tokenResult.onSuccess { token ->
                CoroutineScope(Dispatchers.IO).launch {
                    val result = runCatching {
                        VaultSessionSync(applicationContext, { oneDriveAuthManager.acquireTokenSilently() }).inspectVaultConflicts()
                    }
                    runOnUiThread { onComplete(result) }
                }
            }.onFailure { error -> runOnUiThread { onComplete(Result.failure(error)) } }
        }
    }

    /** Read-only connectivity probe: system DNS + unauthenticated HTTPS to Microsoft Graph. No meeting data or tokens. */
    private fun runNetworkDiagnostic(onComplete: (Result<String>) -> Unit) {
        CoroutineScope(Dispatchers.IO).launch {
            val report = runCatching {
                val addresses = try {
                    InetAddress.getAllByName("graph.microsoft.com")
                } catch (error: Throwable) {
                    throw IllegalStateException("DNS hệ thống: THẤT BẠI (" + error.javaClass.simpleName + ": " + (error.message ?: "không rõ lỗi") + ").", error)
                }
                if (addresses.isEmpty()) throw IllegalStateException("DNS hệ thống: không trả về địa chỉ IP.")
                val dnsLine = "DNS hệ thống: OK (tìm thấy " + addresses.size + " địa chỉ)."
                val connection = (URL("https://graph.microsoft.com/v1.0/").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 12000
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val status = connection.responseCode
                    val httpsLine = if (status == 401 || status == 403) {
                        "HTTPS/TLS: OK (Graph phản hồi HTTP " + status + "; chưa gửi thông tin đăng nhập)."                    } else {                        "HTTPS/TLS: đã kết nối được (Graph phản hồi HTTP " + status + ")."
                    }
                    dnsLine + "\n" + httpsLine + "\nPhép thử chỉ đọc; không truy cập Vault và không gửi dữ liệu cuộc họp."
                } catch (error: Throwable) {
                    throw IllegalStateException(dnsLine + "\nHTTPS/TLS: THẤT BẠI (" + error.javaClass.simpleName + ": " + (error.message ?: "không rõ lỗi") + ").", error)
                } finally {
                    connection.disconnect()
                }
            }
            runOnUiThread { onComplete(report) }
        }
    }

    private fun checkAndRestoreRemoteUpdate(uri: Uri, onComplete: (Result<AudioSelection?>) -> Unit) {
        if (!shouldContinueAutoSyncNow()) {
            onComplete(Result.success(null))
            return
        }
        // The revision poll and full-catalog pass share one process-wide gate.
        // A read-only poll must not race a catalog pass or queue behind another poll.
        if (!VaultOperationCoordinator.tryAcquireActivityGate()) {
            onComplete(Result.success(null))
            return
        }
        val callbackResolved = AtomicBoolean(false)
        try {
            oneDriveAuthManager.acquireTokenSilently { tokenResult ->
                if (!callbackResolved.compareAndSet(false, true)) return@acquireTokenSilently
                tokenResult.onSuccess { token ->
                    if (!shouldContinueAutoSyncNow()) {
                        VaultOperationCoordinator.releaseActivityGate()
                        onComplete(Result.success(null))
                        return@onSuccess
                    }
                    CoroutineScope(Dispatchers.IO).launch {
                        val result = runCatching {
                            if (!shouldContinueAutoSyncNow()) return@runCatching null
                            val sync = VaultSessionSync(
                                applicationContext, { token },
                                shouldContinueAutoSync = ::shouldContinueAutoSyncNow
                            )
                            if (!sync.hasRemoteUpdate(uri.toString())) null
                            else {
                                val restored = sync.restore(uri.toString())
                                AudioSelection(restored.audioUri, restored.audioName, restored.audioSize)
                            }
                        }
                        runOnUiThread {
                            try {
                                onComplete(result)
                            } finally {
                                VaultOperationCoordinator.releaseActivityGate()
                            }
                        }
                    }
                }.onFailure { error ->
                    runOnUiThread {
                        try {
                            onComplete(Result.failure(error))
                        } finally {
                            VaultOperationCoordinator.releaseActivityGate()
                        }
                    }
                }
            }
        } catch (error: Throwable) {
            if (callbackResolved.compareAndSet(false, true)) {
                VaultOperationCoordinator.releaseActivityGate()
                runOnUiThread { onComplete(Result.failure(error)) }
            }
        }
    }

    private fun importRemoteSessions(onComplete: (Result<com.donglq.meetingnote.sync.VaultImportSummary>) -> Unit) {
        // The standalone import action must share the same process-wide gate as
        // AutoSync and revision polling. Without this, a manual import can start a
        // second full Graph catalog scan while another sync is already running.
        if (!VaultOperationCoordinator.tryAcquireActivityGate()) {
            onComplete(Result.failure(
                IllegalStateException("Một tác vụ đồng bộ Vault khác đang chạy. Hãy đợi tác vụ đó hoàn tất.")
            ))
            return
        }

        val mainHandler = Handler(Looper.getMainLooper())
        val callbackResolved = AtomicBoolean(false)
        val tokenTimeout = Runnable {
            if (callbackResolved.compareAndSet(false, true)) {
                VaultOperationCoordinator.releaseActivityGate()
                onComplete(Result.failure(
                    IllegalStateException("MSAL không phản hồi yêu cầu token sau 45 giây. Khóa đồng bộ đã được giải phóng.")
                ))
            }
        }
        mainHandler.postDelayed(tokenTimeout, 45_000L)

        try {
            oneDriveAuthManager.acquireTokenSilently { tokenResult ->
                if (!callbackResolved.compareAndSet(false, true)) return@acquireTokenSilently
                mainHandler.removeCallbacks(tokenTimeout)
                tokenResult.onSuccess {
                    CoroutineScope(Dispatchers.IO).launch {
                        val result = runCatching {
                            VaultSessionSync(
                                applicationContext,
                                { oneDriveAuthManager.acquireTokenSilently() }
                            ).importMissingRemoteSessions()
                        }
                        runOnUiThread {
                            try {
                                onComplete(result)
                            } finally {
                                VaultOperationCoordinator.releaseActivityGate()
                            }
                        }
                    }
                }.onFailure { error ->
                    runOnUiThread {
                        try {
                            onComplete(Result.failure(error))
                        } finally {
                            VaultOperationCoordinator.releaseActivityGate()
                        }
                    }
                }
            }
        } catch (error: Throwable) {
            if (callbackResolved.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(tokenTimeout)
                VaultOperationCoordinator.releaseActivityGate()
                runOnUiThread { onComplete(Result.failure(error)) }
            }
        }
    }

    private fun describeAudio(uri: Uri): AudioSelection {
        // SAF/document providers are external boundaries: query(), cursor access,
        // and even DISPLAY_NAME/SIZE may throw for stale or unusual document URIs.
        // Metadata is optional; a provider failure must never crash the Activity.
        val selection = runCatching {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0) runCatching { cursor.getString(nameIndex) }.getOrNull() else null
                val size = if (sizeIndex >= 0) runCatching {
                    if (cursor.isNull(sizeIndex)) null else cursor.getLong(sizeIndex)
                }.getOrNull() else null
                AudioSelection(uri, name?.takeIf { it.isNotBlank() } ?: "Tệp âm thanh", size)
            }
        }.getOrNull()
        return selection ?: AudioSelection(uri, uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "Tệp âm thanh", null)
    }

    private fun startRecording(): String? {
        return try {
            val directory = File(filesDir, "recordings").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val output = File(directory, "MeetingNote_" + stamp + ".m4a")
            startForegroundService(Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_START))
            RecordingService.startRecorder(output)
            activeRecording = output
            ActivityLog.record(applicationContext, "RECORDING", "started", details = mapOf("fileExt" to "m4a"))
            null
        } catch (error: Exception) {
            RecordingService.stopRecorder()
            activeRecording = null
            ActivityLog.record(applicationContext, "RECORDING", "start_failed", "ERROR", error = error)
            error.message ?: "Không thể bắt đầu ghi âm. Hãy kiểm tra quyền micro."
        }
    }

    private fun pauseRecording(): Boolean {
        val paused = RecordingService.pauseRecorder()
        ActivityLog.record(applicationContext, "RECORDING", "pause", if (paused) "OK" else "ERROR")
        return paused
    }

    private fun resumeRecording(): Boolean {
        val resumed = RecordingService.resumeRecorder()
        ActivityLog.record(applicationContext, "RECORDING", "resume", if (resumed) "OK" else "ERROR")
        return resumed
    }

    private fun activeRecordingSelection(): AudioSelection? {
        val output = activeRecording ?: RecordingService.currentRecordingFile() ?: return null
        activeRecording = output
        return AudioSelection(Uri.fromFile(output), output.name, output.length())
    }

    private suspend fun stopRecording(): AudioSelection? {
        val output = activeRecording
        val stopped = withContext(Dispatchers.IO) { RecordingService.stopRecorder() }
        activeRecording = null
        stopService(Intent(this, RecordingService::class.java))
        val file = stopped ?: output
        val readyFile = file?.takeIf { it.exists() && it.length() > 0L }
        val selection = when {
            readyFile != null -> AudioSelection(Uri.fromFile(readyFile), readyFile.name, readyFile.length())
            file != null && RecordingService.currentPcmFile() != null ->
                AudioSelection(Uri.fromFile(file), file.name, null)
            else -> null
        }
        ActivityLog.record(
            applicationContext, "RECORDING", "stopped",
            if (selection != null) "OK" else "WARN",
            details = mapOf("bytes" to (selection?.sizeBytes ?: 0L),
                "pcmBytes" to RecordingService.capturedPcmBytes())
        )
        return selection
    }

    override fun onDestroy() {
        // Recording belongs to the foreground service, not the Activity lifecycle.
        super.onDestroy()
    }
}

private data class AudioSelection(val uri: Uri, val name: String, val sizeBytes: Long?)

private val audioSelectionSaver = Saver<AudioSelection?, String>(
    save = { audio -> audio?.uri?.toString().orEmpty() },
    restore = { savedUri ->
        savedUri.takeIf { it.isNotBlank() }?.let { value ->
            val uri = Uri.parse(value)
            AudioSelection(uri, uri.lastPathSegment ?: "Tệp âm thanh", null)
        }
    }
)


@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeetingNoteHome(
    describeAudio: (Uri) -> AudioSelection,
    startRecording: () -> String?,
    stopRecording: suspend () -> AudioSelection?,
    activeRecordingSelection: () -> AudioSelection?,
    pauseRecording: () -> Boolean,
    resumeRecording: () -> Boolean,
    oneDriveStatus: String,
    lastUserInteractionElapsed: Long,
    onConnectOneDrive: () -> Unit,
    onImportRemoteSessions: ((Result<com.donglq.meetingnote.sync.VaultImportSummary>) -> Unit) -> Unit,
    onInspectVaultLinks: ((Result<List<com.donglq.meetingnote.sync.VaultLinkGroup>>) -> Unit) -> Unit,
    onInspectVaultInventory: ((Result<com.donglq.meetingnote.sync.VaultInventoryReport>) -> Unit) -> Unit,
    onResetAllData: ((Result<String>) -> Unit) -> Unit,
    onInspectVaultConflicts: ((Result<List<com.donglq.meetingnote.sync.VaultConflictReport>>) -> Unit) -> Unit,
    onNetworkDiagnostic: ((Result<String>) -> Unit) -> Unit,
    onAutoSyncCheck: (Uri, (Result<AudioSelection?>) -> Unit) -> Unit,
    onAutoSyncAll: ((String) -> Unit, (Result<String>) -> Unit) -> Unit,
    onManualVaultSync: ((String) -> Unit, (Result<String>) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    // Process scope survives Activity recreation; foreground service keeps the task visible.
    val taskScope: CoroutineScope = AsrProcessScope.scope
    val asrEngine = remember(context) { GipformerAsrEngine(context.applicationContext) }

    var selectedAudio by rememberSaveable(stateSaver = audioSelectionSaver) { mutableStateOf<AudioSelection?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var isRecordingPaused by remember { mutableStateOf(false) }
    var showRecordReminder by remember { mutableStateOf(true) }
    var recordingError by remember { mutableStateOf<String?>(null) }
    var isRecognizing by remember { mutableStateOf(AsrProcessingService.isRunning) }
    // Absolute byte cursor into the durable 16 kHz mono PCM spool.
    // It is preserved across pause/resume and persisted for recovery.
    var liveAsrProcessedBytes by remember { mutableStateOf(0L) }
    var asrProgress by remember { mutableStateOf(0f) }
    var activeWorkspacePage by rememberSaveable { mutableStateOf("workspace") }
    BackHandler(enabled = activeWorkspacePage != "workspace") {
        activeWorkspacePage = "workspace"
    }
    var transcriptFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var selectedTranscriptText by remember { mutableStateOf("") }
    var activeMarkupTool by rememberSaveable { mutableStateOf("highlight") }
    var selectedHighlightColor by rememberSaveable { mutableStateOf("#3988E8") }
    var fingerMarkupEnabled by rememberSaveable { mutableStateOf(false) }
    var reviewNoteDraft by remember { mutableStateOf("") }
    var reviewNoteType by remember { mutableStateOf("Ý kiến cá nhân") }
    var personalReviewNotes by remember { mutableStateOf<List<PersonalReviewNote>>(emptyList()) }
    var transcriptHighlights by remember { mutableStateOf<List<TranscriptHighlight>>(emptyList()) }
    var deletedAnnotationIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showReviewDialog by remember { mutableStateOf(false) }
    var showSavedNotesDialog by remember { mutableStateOf(false) }
    var showSavedMeetingsDialog by remember { mutableStateOf(false) }
    var showRenameMeetingDialog by remember { mutableStateOf(false) }
    var renameMeetingDraft by remember { mutableStateOf("") }
    var savedMeetingSessions by remember { mutableStateOf<List<SavedMeetingSession>>(emptyList()) }
    var sessionPendingDeletion by remember { mutableStateOf<SavedMeetingSession?>(null) }
    var showSourcePreviewDialog by remember { mutableStateOf(false) }
    var showRawAsrDialog by remember { mutableStateOf(false) }
    var showLearningDialog by remember { mutableStateOf(false) }
    var learningSourceDraft by remember { mutableStateOf("") }
    var learningReplacementDraft by remember { mutableStateOf("") }
    var learningSegmentIndex by remember { mutableStateOf<Int?>(null) }
    var learningSegmentTextDraft by remember { mutableStateOf("") }
    var learnedPhrases by remember { mutableStateOf<List<AsrLearningStore.LearnedPhrase>>(emptyList()) }
    var sourcePreviewText by remember { mutableStateOf("") }
    var transcriptSegments by remember { mutableStateOf<List<TranscriptSegment>>(emptyList()) }
    // Transcript text is derived from the recognized/saved segments, so the
    // original-text panel cannot drift away from the segment list.
    val transcriptText = remember(transcriptSegments) { formatTranscriptSegments(transcriptSegments) }
    val transcriptSpeakerIds = remember(transcriptSegments) { transcriptSegments.mapNotNull { it.speakerId }.distinct() }
    LaunchedEffect(activeWorkspacePage, transcriptSegments.size, transcriptText.length) {
        ActivityLog.record(
            context, "UI", "transcript_panel_state",
            details = mapOf(
                "page" to activeWorkspacePage,
                "segmentCount" to transcriptSegments.size,
                "textChars" to transcriptText.length
            )
        )
    }
    // Invalidates an in-flight draft restore if a newer ASR pass starts first.
    var transcriptLoadGeneration by remember { mutableStateOf(0) }
    var transcriptStatus by remember { mutableStateOf<String?>(null) }
    var transcriptError by remember { mutableStateOf<String?>(null) }
    var meetingTitle by remember { mutableStateOf("") }
    var meetingNotes by remember { mutableStateOf("") }
    var markupUndoStack by remember { mutableStateOf<List<MarkupUndoSnapshot>>(emptyList()) }
    var markupRedoStack by remember { mutableStateOf<List<MarkupUndoSnapshot>>(emptyList()) }
    val currentMarkupSnapshot: () -> MarkupUndoSnapshot = {
        MarkupUndoSnapshot(transcriptHighlights.toList(), meetingNotes, deletedAnnotationIds.toSet())
    }
    val saveMarkupUndo: () -> Unit = {
        markupUndoStack = (markupUndoStack + currentMarkupSnapshot()).takeLast(30)
        markupRedoStack = emptyList()
    }
    var mainContentFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var selectedMainText by remember { mutableStateOf("") }
    var mainContentExpanded by remember { mutableStateOf(false) }
    var transcriptExpanded by remember { mutableStateOf(false) }
    var speakerViewEnabled by rememberSaveable { mutableStateOf(true) }
    var speakerMenuForIndex by remember { mutableStateOf<Int?>(null) }
    var speakerSplitRunStart by remember { mutableStateOf<Int?>(null) }
    var speakerSplitAssignments by remember { mutableStateOf<Map<Int, String?>>(emptyMap()) }
    var speakerSplitMenuIndex by remember { mutableStateOf<Int?>(null) }
    var manualSplitSegmentIndex by remember { mutableStateOf<Int?>(null) }
    var manualSplitText by remember { mutableStateOf("") }
    var manualSplitAssignments by remember { mutableStateOf<List<String?>>(emptyList()) }
    var manualSplitMenuIndex by remember { mutableStateOf<Int?>(null) }
    var editingReviewNoteId by remember { mutableStateOf<String?>(null) }
    var meetingKeywords by remember { mutableStateOf("") }
    var timedNotes by remember { mutableStateOf<List<TimedMeetingNote>>(emptyList()) }
    var quickNoteText by remember { mutableStateOf("") }
    var recordingStartedAtElapsed by remember { mutableStateOf<Long?>(null) }
    var segmentAnnotations by remember { mutableStateOf<Map<String, SegmentAnnotation>>(emptyMap()) }
    var workspaceLoadedFor by remember { mutableStateOf<String?>(null) }
    var remoteRefreshVersion by remember { mutableStateOf(0) }
    var exportTextPending by remember { mutableStateOf<String?>(null) }
    var pendingAudioExcerptRanges by remember { mutableStateOf<List<AudioExcerptRange>>(emptyList()) }
    var audioExcerptStatus by remember { mutableStateOf<String?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var isPreparingAudio by remember { mutableStateOf(false) }
    var playbackPosition by remember { mutableStateOf(0) }
    var playbackDuration by remember { mutableStateOf(0) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showVaultDialog by remember { mutableStateOf(false) }
    var showAppMenu by remember { mutableStateOf(false) }
    var showOneDriveDialog by remember { mutableStateOf(false) }
    var syncTestStatus by remember { mutableStateOf<String?>( "Chưa có nhật ký đồng bộ trong phiên mở ứng dụng này. Bật Tự động đồng bộ để bắt đầu theo dõi." ) }
    var syncErrorDetails by rememberSaveable { mutableStateOf<String?>(null) }
    // Keep a chronological in-memory history instead of replacing the previous
    // diagnostic message. The latest entry is shown at the bottom of the scroll area.
    var syncDiagnosticLog by remember { mutableStateOf(listOf<String>()) }
    fun recordSyncFailure(operation: String, error: Throwable) {
        val packageInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val version = packageInfo?.let { info ->
            @Suppress("DEPRECATION") val versionCode = info.versionCode
            "${info.versionName ?: "unknown"} ($versionCode)"
        } ?: "unknown"
        val trace = error.stackTraceToString().lineSequence().take(45).joinToString("\n")
        syncErrorDetails = buildString {
            appendLine("MEETINGNOTE SYNC DIAGNOSTIC")
            appendLine("Thời điểm: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.US).format(java.util.Date())}")
            appendLine("Thao tác: $operation")
            appendLine("Ứng dụng: $version")
            appendLine("Android API: ${android.os.Build.VERSION.SDK_INT}")
            appendLine("Thiết bị: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
            appendLine("Lỗi: ${error.javaClass.name}: ${error.localizedMessage ?: "(không có thông báo)"}")
            var cause = error.cause
            var depth = 1
            while (cause != null && cause !== error && depth <= 5) {
                appendLine("Nguyên nhân $depth: ${cause.javaClass.name}: ${cause.localizedMessage ?: "(không có thông báo)"}")
                cause = cause.cause
                depth++
            }
            appendLine("--- Stack trace (tối đa 45 dòng) ---")
            append(trace)
        }.replace(Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/-]+=*"), "Bearer [REDACTED]")
    }
    LaunchedEffect(oneDriveStatus) {
        if (oneDriveStatus.isNotBlank()) syncTestStatus = oneDriveStatus
    }
    LaunchedEffect(syncTestStatus, syncErrorDetails) {
        val status = syncTestStatus
        if (!status.isNullOrBlank()) {
            val timestamp = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.getDefault())
                .format(java.util.Date())
            val entry = buildString {
                append("[").append(timestamp).append("] ").append(status)
                syncErrorDetails?.takeIf { it.isNotBlank() }?.let {
                    append("\n").append(it)
                }
            }
            if (syncDiagnosticLog.lastOrNull() != entry) {
                syncDiagnosticLog = (syncDiagnosticLog + entry).takeLast(300)
            }
        }
    }
    var vaultInventorySummary by remember { mutableStateOf<com.donglq.meetingnote.sync.VaultImportSummary?>(null) }
    var vaultInventoryDiagnostics by remember { mutableStateOf<com.donglq.meetingnote.sync.VaultInventoryReport?>(null) }
    var vaultInventoryDiagnosticStatus by remember { mutableStateOf<String?>(null) }
    var showVaultResetDialog by remember { mutableStateOf(false) }
    var vaultResetStatus by remember { mutableStateOf<String?>(null) }
    var vaultLinkDiagnostics by remember { mutableStateOf<List<com.donglq.meetingnote.sync.VaultLinkGroup>?>(null) }
    var vaultLinkDiagnosticStatus by remember { mutableStateOf<String?>(null) }
    var vaultConflictDiagnostics by remember { mutableStateOf<List<com.donglq.meetingnote.sync.VaultConflictReport>?>(null) }
    var vaultConflictDiagnosticStatus by remember { mutableStateOf<String?>(null) }
    var syncAutoEnabled by remember {
        mutableStateOf(context.getSharedPreferences("meetingnote_sync", android.content.Context.MODE_PRIVATE)
            .getBoolean("auto_sync_enabled", false))
    }
    // A remote restore is not a user edit. Do not immediately publish editor state
    // back to OneDrive until the user makes a deliberate change after the restore.
    var suppressAutoUploadForUri by remember { mutableStateOf<String?>(null) }
    var publicStorageStatus by remember { mutableStateOf<String?>(null) }
    var publicStorageTree by remember { mutableStateOf(context.getSharedPreferences("meetingnote_storage", android.content.Context.MODE_PRIVATE).getString("music_tree_uri", null)?.let(Uri::parse)) }
    var personalNotePreview by remember { mutableStateOf<PersonalReviewNote?>(null) }
    var notePendingDeletion by remember { mutableStateOf<PersonalReviewNote?>(null) }
    var transcriptTextLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    fun markSessionEdited() { suppressAutoUploadForUri = null }

    val musicFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }.onSuccess {
                publicStorageTree = uri
                context.getSharedPreferences("meetingnote_storage", android.content.Context.MODE_PRIVATE)
                    .edit().putString("music_tree_uri", uri.toString()).apply()
                publicStorageStatus = "Đã cấp quyền thư mục lưu. MeetingNote sẽ tự tạo mnote bên trong."
            }.onFailure { error ->
                publicStorageStatus = "Không giữ được quyền thư mục: ${error.localizedMessage ?: "hãy chọn lại Music"}"
            }
        } else {
            publicStorageStatus = "Chưa chọn thư mục Music. Bạn có thể chọn lại trong cài đặt lưu trữ."
        }
    }


    DisposableEffect(selectedAudio?.uri) {
        onDispose {
            runCatching { mediaPlayer?.stop() }
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
        }
    }
    LaunchedEffect("asr-service-state") {
        val preferences = context.getSharedPreferences(AsrProcessingService.PREFERENCES, android.content.Context.MODE_PRIVATE)
        while (true) {
            val running = AsrProcessingService.isRunning
            if (isRecognizing != running) isRecognizing = running
            if (running) {
                asrProgress = preferences.getFloat(AsrProcessingService.KEY_PROGRESS, asrProgress).coerceIn(0f, 1f)
                transcriptStatus = preferences.getString(AsrProcessingService.KEY_MESSAGE, null)
                    ?: "Đang xử lý nhận dạng offline trong nền…"
            }
            delay(750)
        }
    }

    LaunchedEffect(mediaPlayer, isPlaying) {
        while (isPlaying && mediaPlayer != null) {
            playbackPosition = runCatching { mediaPlayer?.currentPosition ?: 0 }.getOrDefault(0)
            delay(250)
        }
    }

    LaunchedEffect(meetingNotes) {
        if (mainContentFieldValue.text != meetingNotes) {
            mainContentFieldValue = TextFieldValue(meetingNotes, selection = TextRange(meetingNotes.length))
            selectedMainText = ""
        }
    }

    LaunchedEffect(transcriptText, transcriptHighlights) {
        val transcriptChanged = transcriptFieldValue.text != transcriptText
        val oldSelection = transcriptFieldValue.selection
        val safeSelection = if (transcriptChanged) {
            TextRange(transcriptText.length)
        } else {
            TextRange(
                oldSelection.start.coerceIn(0, transcriptText.length),
                oldSelection.end.coerceIn(0, transcriptText.length)
            )
        }
        transcriptFieldValue = TextFieldValue(
            buildTranscriptAnnotatedString(transcriptText, transcriptHighlights),
            selection = safeSelection
        )
        if (transcriptChanged) selectedTranscriptText = ""
    }

    // Persist the open meeting synchronously from the Activity lifecycle when Android
    // backgrounds the screen (including automatic screen lock). lifecycleScope survives
    // ON_STOP and is cancelled only if the Activity is destroyed.
    val lifecycleActivity = context as? ComponentActivity
    var isActivityForeground by remember {
        mutableStateOf(lifecycleActivity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true)
    }
    DisposableEffect(lifecycleActivity, selectedAudio?.uri, meetingTitle, meetingNotes, meetingKeywords,
        timedNotes, segmentAnnotations, personalReviewNotes, transcriptHighlights, deletedAnnotationIds,
        transcriptSegments, workspaceLoadedFor, isRecording, isRecordingPaused) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                isActivityForeground = true
            } else if (event == Lifecycle.Event.ON_STOP) {
                isActivityForeground = false
                val audio = selectedAudio
                if (audio != null && workspaceLoadedFor == audio.uri.toString()) {
                    val workspace = MeetingWorkspace(meetingTitle, meetingNotes, meetingKeywords,
                        timedNotes, segmentAnnotations, personalReviewNotes, transcriptHighlights, deletedAnnotationIds)
                    val transcriptSnapshot = transcriptSegments.toList()
                    lifecycleActivity?.lifecycleScope?.launch(Dispatchers.IO) {
                        runCatching {
                            saveMeetingWorkspace(context, audio.uri.toString(), workspace)
                            if (transcriptSnapshot.isNotEmpty()) {
                                saveTranscriptDraft(context, audio, transcriptSnapshot)
                            }
                        }
                    }
                }
            }
        }
        lifecycleActivity?.lifecycle?.addObserver(observer)
        onDispose { lifecycleActivity?.lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) showRecordReminder = false
    }

    LaunchedEffect(selectedAudio?.uri, workspaceLoadedFor) {
        val audio = selectedAudio ?: return@LaunchedEffect
        if (workspaceLoadedFor != audio.uri.toString()) return@LaunchedEffect
        val livePcm = RecordingService.currentPcmFile() ?: return@LaunchedEffect
        val expectedPcmPath = audio.uri.path?.let { path ->
            File(File(path).parentFile, File(path).nameWithoutExtension + ".pcm").absolutePath
        } ?: return@LaunchedEffect
        if (livePcm.absolutePath != expectedPcmPath) return@LaunchedEffect
        activeWorkspacePage = "workspace"
        val cursorPreferences = context.getSharedPreferences("meetingnote_live_asr", android.content.Context.MODE_PRIVATE)
        val cursorKey = "pcm_cursor_" + audio.uri.toString()
        var offset = maxOf(liveAsrProcessedBytes, cursorPreferences.getLong(cursorKey, 0L))
        liveAsrProcessedBytes = offset
        val windowBytes = 16_000 * 2 * 10
        val liveOperationId = ActivityLog.newOperationId()
        try {
            if (isRecording) {
                transcriptStatus = "Đang khởi tạo Gipformer offline…"
                ActivityLog.record(context, "ASR_LIVE", "started", operationId = liveOperationId,
                    details = mapOf("windowSeconds" to 10, "cursorBytes" to offset))
            }
            // Keep one worker for the whole recording. Pausing waits without cancelling
            // an in-flight window, so the byte cursor and transcript append stay atomic.
            while (true) {
                if (isRecordingPaused) {
                    transcriptStatus = "Đang tạm dừng phụ đề trực tiếp…"
                    delay(300)
                    continue
                }
                if (!isRecording) break
                val available = RecordingService.capturedPcmBytes()
                if (available - offset >= windowBytes) {
                    val pcm = withContext(Dispatchers.IO) {
                        RecordingService.readPcmChunk(offset, windowBytes)
                    }
                    if (pcm.size < windowBytes) {
                        delay(250)
                    } else {
                        transcriptStatus = "Đang nhận dạng trực tiếp · đã xử lý ${offset / 32_000}s"
                        val segment = asrEngine.transcribePcmWindow(pcm, offset / 2)
                        offset += pcm.size
                        liveAsrProcessedBytes = offset
                        cursorPreferences.edit().putLong(cursorKey, offset).apply()
                        if (segment != null) {
                            markSessionEdited()
                            transcriptSegments = transcriptSegments + segment
                            withContext(Dispatchers.IO) { saveTranscriptDraft(context, audio, transcriptSegments) }
                            transcriptStatus = "Phụ đề trực tiếp · ${transcriptSegments.size} đoạn · ${offset / 32_000}s âm thanh đã xử lý"
                        }
                    }
                } else {
                    delay(350)
                }
            }

            // Drain queued full windows after stop, then process the final short tail.
            // This preserves every audio window even when ASR lagged behind capture.
            if (!isRecording && !isRecordingPaused) {
                var available = RecordingService.capturedPcmBytes()
                while (available - offset >= windowBytes) {
                    val pcm = withContext(Dispatchers.IO) {
                        RecordingService.readPcmChunk(offset, windowBytes)
                    }
                    if (pcm.size < windowBytes) break
                    val segment = asrEngine.transcribePcmWindow(pcm, offset / 2)
                    offset += pcm.size
                    liveAsrProcessedBytes = offset
                    cursorPreferences.edit().putLong(cursorKey, offset).apply()
                    if (segment != null) {
                        markSessionEdited()
                        transcriptSegments = transcriptSegments + segment
                            withContext(Dispatchers.IO) { saveTranscriptDraft(context, audio, transcriptSegments) }
                    }
                    available = RecordingService.capturedPcmBytes()
                }
                val remaining = (available - offset).coerceAtLeast(0L).toInt()
                // Process every remaining sample, including a tail shorter than one second.
                if (remaining > 0) {
                    val pcm = withContext(Dispatchers.IO) {
                        RecordingService.readPcmChunk(offset, remaining)
                    }
                    if (pcm.isNotEmpty()) {
                        val segment = asrEngine.transcribePcmWindow(pcm, offset / 2)
                        offset += pcm.size
                        liveAsrProcessedBytes = offset
                        cursorPreferences.edit().putLong(cursorKey, offset).apply()
                        if (segment != null) {
                            markSessionEdited()
                            transcriptSegments = transcriptSegments + segment
                            withContext(Dispatchers.IO) { saveTranscriptDraft(context, audio, transcriptSegments) }
                        }
                    }
                }
                withContext(Dispatchers.IO) {
                    saveTranscriptDraft(context, audio, transcriptSegments)
                }
                ActivityLog.record(context, "ASR_LIVE", "finished", operationId = liveOperationId,
                    details = mapOf("processedBytes" to offset, "segmentCount" to transcriptSegments.size))
                transcriptStatus = if (transcriptSegments.isEmpty()) {
                    "Không nhận ra lời nói rõ ràng trong bản ghi."
                } else {
                    "Hoàn tất phụ đề trực tiếp · ${transcriptSegments.size} đoạn"
                }
                if (audio.uri.path?.let { File(it).isFile && File(it).length() > 1_024L } == true) {
                    RecordingService.releasePcmSpool()
                }
                cursorPreferences.edit().remove(cursorKey).apply()
            }
        } catch (error: Exception) {
            ActivityLog.record(context, "ASR_LIVE", "failed", "ERROR", liveOperationId,
                details = mapOf("processedBytes" to offset), error = error)
            transcriptError = error.localizedMessage ?: "ASR trực tiếp gặp lỗi."
            transcriptStatus = "Ghi âm vẫn được giữ; có thể nhận dạng lại sau khi kết thúc."
        }
    }

    // Hide the oversized record shortcut 15 seconds after the user's latest
    // interaction with another control. Recording and paused sessions are
    // deliberately excluded; the compact toolbar controls remain available.
    LaunchedEffect(lastUserInteractionElapsed, isRecording, isRecordingPaused) {
        if (lastUserInteractionElapsed <= 0L || isRecording || isRecordingPaused) return@LaunchedEffect
        delay(15_000)
        if (!isRecording && !isRecordingPaused) showRecordReminder = false
    }

    LaunchedEffect(Unit) {
        learnedPhrases = withContext(Dispatchers.IO) { AsrLearningStore.load(context) }
    }

    LaunchedEffect(Unit) {
        if (publicStorageTree == null) {
            publicStorageStatus = "Chọn thư mục Music để MeetingNote lưu audio và ghi chú."
            musicFolderPicker.launch(null)
        }
        // Resume only an actively recording session. Do not auto-open the newest
        // downloaded/completed meeting on cold start; the user chooses it explicitly.
        val activeFile = RecordingService.currentRecordingFile()
        if (activeFile != null && selectedAudio == null) {
            selectedAudio = AudioSelection(Uri.fromFile(activeFile), activeFile.name, activeFile.length())
            isRecording = RecordingService.isRecordingActive()
            isRecordingPaused = RecordingService.isRecordingPaused()
            recordingStartedAtElapsed = SystemClock.elapsedRealtime()
        }
    }

    LaunchedEffect(selectedAudio?.uri, remoteRefreshVersion) {
        val audio = selectedAudio ?: return@LaunchedEffect
        val openOperationId = ActivityLog.newOperationId()
        val audioKey = audio.uri.toString()
        val loadGeneration = transcriptLoadGeneration
        ActivityLog.record(
            context, "SESSION", "open_started", operationId = openOperationId,
            details = mapOf(
                "uriScheme" to audio.uri.scheme,
                "fileExt" to audio.name.substringAfterLast('.', "").lowercase(Locale.US),
                "bytes" to (audio.sizeBytes ?: 0L)
            )
        )

        // Clear the previous meeting immediately. Never leave its transcript or
        // important content visible while a different session is being loaded.
        workspaceLoadedFor = null
        // Opening an existing meeting is a read operation, not an edit.
        // Suppress the initial AutoSync upload until a real user edit occurs.
        suppressAutoUploadForUri = audioKey
        transcriptFieldValue = TextFieldValue("")
        transcriptSegments = emptyList()
        transcriptHighlights = emptyList()
        deletedAnnotationIds = emptySet()
        transcriptStatus = "Đang mở phiên họp…"
        transcriptError = null
        meetingTitle = ""
        meetingNotes = ""
        meetingKeywords = ""
        timedNotes = emptyList()
        segmentAnnotations = emptyMap()
        personalReviewNotes = emptyList()
        selectedTranscriptText = ""
        selectedMainText = ""

        val loaded = try {
            withContext(Dispatchers.IO) {
                val workspace = loadMeetingWorkspace(context, audioKey)
                val draft = loadTranscriptDraft(context, audio)
                // A completed local transcript created after a previous deletion is
                // an explicit, user-selected new note. Restore its local catalogue
                // visibility even when the ASR pass happened before the tombstone fix.
                if (!draft.isNullOrEmpty()) {
                    DeletedSessionStore.reviveForFreshAsr(context, audioKey)
                }
                workspace to draft
            }
        } catch (error: Exception) {
            ActivityLog.record(context, "SESSION", "open_failed", "ERROR", openOperationId, error = error)
            transcriptError = "Không mở được dữ liệu phiên họp: ${error.javaClass.simpleName}"
            transcriptStatus = "Lỗi khi đọc dữ liệu đã lưu."
            return@LaunchedEffect
        }
        // ASR may have completed while the initial draft read was still in flight.
        // Never let that older, empty draft overwrite the newly recognized transcript.
        if (selectedAudio?.uri == audio.uri && transcriptLoadGeneration == loadGeneration) {
            val workspace = loaded.first
            val draft = loaded.second
            meetingTitle = workspace.title
            meetingNotes = workspace.notes
            meetingKeywords = workspace.keywords
            timedNotes = workspace.timedNotes
            segmentAnnotations = workspace.segmentAnnotations
            personalReviewNotes = workspace.personalReviewNotes
            transcriptHighlights = workspace.transcriptHighlights
            deletedAnnotationIds = workspace.deletedAnnotationIds
            transcriptSegments = draft.orEmpty()
            transcriptStatus = when {
                !draft.isNullOrEmpty() -> "Đã mở phụ đề đã lưu trên thiết bị."
                audio.uri.scheme == "file" && audio.uri.path?.let { File(it).exists() } == true ->
                    "Phiên này chưa có phụ đề. Nhấn nút ASR trên thanh công cụ để nhận dạng."
                else -> "Chưa có phụ đề đã lưu cho phiên này."
            }
            workspaceLoadedFor = audioKey
            // Keep the in-memory catalogue in step with the session just opened.
            savedMeetingSessions = withContext(Dispatchers.IO) { listSavedMeetingSessions(context) }
            ActivityLog.record(
                context, "SESSION", "open_completed", operationId = openOperationId,
                details = mapOf(
                    "segmentCount" to transcriptSegments.size,
                    "textChars" to formatTranscriptSegments(transcriptSegments).length,
                    "noteCount" to meetingNotes.lines().count { it.isNotBlank() },
                    "highlightCount" to transcriptHighlights.size,
                    "hasWorkspace" to (meetingTitle.isNotBlank() || meetingNotes.isNotBlank() || meetingKeywords.isNotBlank())
                )
            )
        } else {
            ActivityLog.record(context, "SESSION", "open_result_discarded", "WARN", openOperationId)
        }
    }

    LaunchedEffect(selectedAudio?.uri, meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations, personalReviewNotes, transcriptHighlights, deletedAnnotationIds, workspaceLoadedFor, transcriptSegments, isRecording, isRecordingPaused, publicStorageTree) {
        val audio = selectedAudio ?: return@LaunchedEffect
        if (workspaceLoadedFor != audio.uri.toString()) return@LaunchedEffect
        delay(500)
        try {
            val storageResult = withContext(Dispatchers.IO) {
                val workspace = MeetingWorkspace(meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations, personalReviewNotes, transcriptHighlights, deletedAnnotationIds)
                saveMeetingWorkspace(context, audio.uri.toString(), workspace)
                if (!isRecording && !isRecordingPaused) publicStorageTree?.let { syncPublicSessionFiles(context, it, audio.uri, audio.name, workspace, transcriptSegments) } else null
            }
            if (storageResult != null) publicStorageStatus = storageResult
        } catch (error: Exception) {
            publicStorageStatus = "Không lưu được vào Music/mnote: ${error.localizedMessage ?: error.javaClass.simpleName}"
        }
    }

    LaunchedEffect(syncAutoEnabled, isRecording, isRecordingPaused, isActivityForeground, isRecognizing) {
        // ASR/diarization can hold a large native model and PCM working set. Do not
        // start or continue an automatic Vault pass while local recognition runs.
        if (!syncAutoEnabled || !isActivityForeground || isRecording || isRecordingPaused || isRecognizing) return@LaunchedEffect
        while (syncAutoEnabled && isActivityForeground && !isRecording && !isRecordingPaused && !isRecognizing) {
            // Wait for the complete catalog pass (including token acquisition and
            // Vault work) before starting the quiet interval. This prevents overlap.
            val completed = CompletableDeferred<Unit>()
            onAutoSyncAll({ message ->
                syncTestStatus = message
            }) { result ->
                syncTestStatus = result.fold(
                    onSuccess = { syncErrorDetails = null; it },
                    onFailure = {
                        recordSyncFailure("Tự đồng bộ toàn bộ danh mục", it)
                        "Tự đồng bộ danh mục chưa xong: ${it.localizedMessage ?: "Lỗi OneDrive."}"
                    }
                )
                // Vault sync may have merged a remote Workspace into the currently open note.
                // Reload the editor snapshot after the pass so Compose state cannot keep showing
                // stale fields (or write that stale snapshot back through the autosave effect).
                remoteRefreshVersion++
                scope.launch {
                    savedMeetingSessions = withContext(Dispatchers.IO) { listSavedMeetingSessions(context) }
                }
                completed.complete(Unit)
            }
            completed.await()
            if (!syncAutoEnabled || !isActivityForeground || isRecording || isRecordingPaused) break

            // Vietnam local device time: daytime 06:00–21:59 = 15s;
            // nighttime 22:00–05:59 = 90s. Delay starts after the prior pass ends.
            val hour = java.time.LocalTime.now().hour
            val quietWindowMillis = if (hour >= 22 || hour < 6) 90_000L else 15_000L
            delay(quietWindowMillis)
        }
    }

    // The catalog pass is the only automatic remote refresh path. The former
    // 15-second open-note poll duplicated Graph traffic and queued behind the
    // full-catalog scan; remote changes are picked up by the next catalog pass.


    LaunchedEffect(selectedAudio?.uri, transcriptSegments) {
        val audio = selectedAudio
        val segments = transcriptSegments
        if (audio != null && segments.isNotEmpty()) {
            delay(700)
            runCatching {
                withContext(Dispatchers.IO) { saveTranscriptDraft(context, audio, segments) }
            }
        }
    }

    val transcriptExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val content = exportTextPending
        exportTextPending = null
        if (uri != null && content != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                            output.write(content.toByteArray(Charsets.UTF_8))
                            output.flush()
                        } ?: error("Android không mở được vị trí lưu tệp.")
                    }
                    transcriptStatus = "Đã xuất transcript TXT thành công. Bạn có thể tìm tệp trong Download hoặc thư mục vừa chọn."
                    transcriptError = null
                } catch (error: Exception) {
                    transcriptError = error.localizedMessage ?: "Không xuất được transcript TXT. Hãy thử chọn thư mục khác."
                }
            }
        }
    }

    val audioExcerptExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mp4")) { uri ->
        val audio = selectedAudio
        val ranges = pendingAudioExcerptRanges
        if (uri != null && audio != null && ranges.isNotEmpty()) {
            scope.launch {
                audioExcerptStatus = "Đang ghép các đoạn âm thanh trên thiết bị…"
                try {
                    withContext(Dispatchers.IO) { createAudioExcerpt(context, audio.uri, uri, ranges) }
                    audioExcerptStatus = "Đã tạo bản nghe rút gọn từ ${ranges.size} đoạn. File gốc không thay đổi."
                } catch (error: Exception) {
                    audioExcerptStatus = error.localizedMessage ?: "Không tạo được bản nghe rút gọn."
                }
            }
        }
        pendingAudioExcerptRanges = emptyList()
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
            isPlaying = false
            isPreparingAudio = false
            playbackPosition = 0
            playbackDuration = 0
            playbackError = null
            val selection = describeAudio(uri)
            val importOperationId = ActivityLog.newOperationId()
            ActivityLog.record(
                context, "IMPORT", "file_selected", operationId = importOperationId,
                details = mapOf(
                    "uriScheme" to uri.scheme,
                    "fileExt" to selection.name.substringAfterLast('.', "").lowercase(Locale.US),
                    "bytes" to (selection.sizeBytes ?: 0L)
                )
            )
            recordingError = null
            transcriptError = null
            transcriptStatus = "Đang nhập tệp vào bộ nhớ riêng của Mnote…"
            transcriptSegments = emptyList()
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val imported = importExternalAudio(context, uri, selection.name)
                        val internalUri = Uri.fromFile(imported).toString()
                        migrateSessionUri(context, uri.toString(), internalUri, imported.name)
                        imported
                    }
                }.onSuccess { imported ->
                    selectedAudio = AudioSelection(Uri.fromFile(imported), imported.name, imported.length())
                    transcriptStatus = "Đã nhập audio vào Mnote. Có thể chạy ASR và lưu phiên như bản ghi trực tiếp."
                    ActivityLog.record(
                        context, "IMPORT", "private_copy_completed", operationId = importOperationId,
                        details = mapOf("bytes" to imported.length(), "fileExt" to "m4a")
                    )
                }.onFailure { error ->
                    // Keep the source selectable even if private import fails; never discard the user file.
                    selectedAudio = selection
                    transcriptError = "Không nhập được tệp vào bộ nhớ Mnote: ${error.localizedMessage ?: error.javaClass.simpleName}"
                    transcriptStatus = null
                    ActivityLog.record(context, "IMPORT", "private_copy_failed", "ERROR", importOperationId, error = error)
                }
            }
        }
    }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        ActivityLog.record(context, "PERMISSION", "microphone", if (granted) "OK" else "WARN")
        if (granted) {
            recordingError = startRecording()
            isRecording = recordingError == null
            isRecordingPaused = false
            if (isRecording) {
                selectedAudio = activeRecordingSelection()
                liveAsrProcessedBytes = 0L
                recordingStartedAtElapsed = SystemClock.elapsedRealtime()
                quickNoteText = ""
            }
        } else {
            recordingError = "Bạn chưa cấp quyền micro. Có thể bật quyền này trong Cài đặt ứng dụng."
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val isWideTablet = maxWidth >= 840.dp && maxWidth > maxHeight
    val isTabletPortrait = maxWidth >= 600.dp && maxHeight > maxWidth
    // Phone workspace is a fixed viewport: only the text inside each panel scrolls.
    // Reserve space for the two pinned top rows and status area, then size the three
    // workspace panels from the remaining height so transcript growth cannot move
    // the app/recording/markup toolbars off-screen.
    val isCompactPhone = !isWideTablet && !isTabletPortrait
    val phoneWorkspaceHeight = (maxHeight - 170.dp).coerceAtLeast(260.dp)
    val phoneTranscriptHeight = phoneWorkspaceHeight * when {
        activeWorkspacePage == "asr" -> 0.64f
        transcriptExpanded -> 0.60f
        else -> 0.50f
    }
    val phoneImportantHeight = phoneWorkspaceHeight * if (mainContentExpanded) 0.32f else 0.29f
    val phoneHashtagsHeight = (phoneWorkspaceHeight - phoneTranscriptHeight - phoneImportantHeight).coerceAtLeast(72.dp)
    val importantPanel: @Composable () -> Unit = {
            if (activeWorkspacePage == "workspace") Card(modifier = Modifier.fillMaxWidth().then(if (isWideTablet) Modifier.fillMaxHeight() else if (isTabletPortrait) Modifier.fillMaxHeight() else Modifier.height(phoneImportantHeight)), shape = RoundedCornerShape(10.dp)) {
                Column(Modifier.fillMaxSize().padding(5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(modifier = Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("NDQT", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
                        IconButton(onClick = { clipboardManager.setText(AnnotatedString(meetingNotes)) }, enabled = meetingNotes.isNotBlank(), modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Sao chép nội dung quan trọng", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { mainContentExpanded = !mainContentExpanded }) {
                            Icon(if (mainContentExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                contentDescription = if (mainContentExpanded) "Thu nhỏ nội dung" else "Phóng lớn nội dung")
                        }
                    }
                    if (meetingNotes.isBlank()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Chọn đoạn trong nội dung gốc rồi bấm màu để đưa xuống đây.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            meetingNotes.split("\n").filter { it.isNotBlank() }.forEachIndexed { index, item ->
                                val matchingItemHighlights = transcriptHighlights.filter { highlight ->
                                    highlight.colorHex != "__STRIKE__" && highlight.start >= 0 && highlight.end <= transcriptText.length &&
                                        transcriptText.substring(highlight.start, highlight.end).trim().replace(Regex("\\s+"), " ") == item
                                }
                                val matchingOccurrence = meetingNotes.split("\n").filter { it.isNotBlank() }
                                    .take(index + 1).count { it == item } - 1
                                val linkedHighlight = matchingItemHighlights.getOrNull(matchingOccurrence.coerceAtLeast(0))
                                val linkedColor = linkedHighlight?.let {
                                    runCatching { Color(android.graphics.Color.parseColor(it.colorHex)).copy(alpha = 0.24f) }.getOrNull()
                                }
                                Surface(color = linkedColor ?: MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().clickable {
                                    val matchingHighlights = transcriptHighlights.filter { highlight ->
                                        highlight.colorHex != "__STRIKE__" && highlight.start >= 0 && highlight.end <= transcriptText.length &&
                                            transcriptText.substring(highlight.start, highlight.end).trim() == item
                                    }
                                    val occurrence = meetingNotes.split("\n").filter { it.isNotBlank() }
                                        .take(index + 1).count { it == item } - 1
                                    val sourceRange = matchingHighlights.getOrNull(occurrence.coerceAtLeast(0))
                                    if (sourceRange != null) {
                                        sourcePreviewText = transcriptText.substring(sourceRange.start, sourceRange.end).trim()
                                        transcriptFieldValue = TextFieldValue(
                                            buildTranscriptAnnotatedString(transcriptText, transcriptHighlights),
                                            selection = TextRange(sourceRange.start, sourceRange.end)
                                        )
                                    } else {
                                        sourcePreviewText = item
                                    }
                                    mainContentExpanded = false
                                    transcriptExpanded = false
                                    showSourcePreviewDialog = true
                                }) {
                                    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 3.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                        var itemSelection by remember(index, item) { mutableStateOf(TextFieldValue(item)) }
                                        var itemTextLayout by remember(index, item) { mutableStateOf<TextLayoutResult?>(null) }
                                        BasicTextField(
                                            value = itemSelection,
                                            onValueChange = { value ->
                                                itemSelection = value
                                                val range = value.selection
                                                selectedMainText = if (!range.collapsed) value.text.substring(range.min, range.max).trim() else ""
                                            },
                                            readOnly = true,
                                            modifier = Modifier.weight(1f).padding(vertical = 5.dp)
                                                .pointerInput(item, itemTextLayout) {
                                                    awaitEachGesture {
                                                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                                        if (down.type != PointerType.Stylus) return@awaitEachGesture
                                                        val layout = itemTextLayout ?: return@awaitEachGesture
                                                        val startOffset = layout.getOffsetForPosition(down.position).coerceIn(0, item.length)
                                                        var endOffset = startOffset
                                                        val pointerId = down.id
                                                        while (true) {
                                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                                            endOffset = layout.getOffsetForPosition(change.position).coerceIn(0, item.length)
                                                            change.consume()
                                                            if (!change.pressed) break
                                                        }
                                                        val snapped = snapTranscriptSelectionToWords(item, minOf(startOffset, endOffset), maxOf(startOffset, endOffset))
                                                        if (snapped != null) {
                                                            val start = snapped.first
                                                            val end = snapped.last + 1
                                                            itemSelection = itemSelection.copy(selection = TextRange(start, end))
                                                            selectedMainText = item.substring(start, end).trim()
                                                        }
                                                    }
                                                },
                                            textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                                            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                                            onTextLayout = { itemTextLayout = it }
                                        )
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                            IconButton(
                                                onClick = {
                                                    val word = selectedMainText.trim()
                                                    val tag = "#" + word.replace(Regex("\\s+"), "_").replace(Regex("[^\\p{L}\\p{N}_]"), "")
                                                    val existing = meetingKeywords.split(Regex("\\s+")).filter { it.isNotBlank() }
                                                    if (tag.length > 1 && existing.none { it.equals(tag, ignoreCase = true) }) { markSessionEdited(); meetingKeywords = (existing + tag).joinToString(" ") }
                                                    selectedMainText = ""
                                                    itemSelection = itemSelection.copy(selection = TextRange.Zero)
                                                },
                                                enabled = selectedMainText.isNotBlank(),
                                                modifier = Modifier.size(40.dp)
                                            ) { Icon(Icons.Default.Tag, contentDescription = "Thêm từ đang chọn vào hashtag", modifier = Modifier.size(22.dp)) }
                                            IconButton(onClick = {
                                                 markSessionEdited()
                                                linkedHighlight?.let { source ->
                                                    deletedAnnotationIds = deletedAnnotationIds + source.id
                                                    transcriptHighlights = transcriptHighlights.filterNot { it.id == source.id }
                                                }
                                                meetingNotes = meetingNotes.split("\n").filterIndexed { i, _ -> i != index }.joinToString("\n")
                                                selectedMainText = ""
                                            }, modifier = Modifier.size(40.dp)) {
                                                Icon(Icons.Default.Delete, contentDescription = "Xóa ý", modifier = Modifier.size(22.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
    
    
    }

    val hashtagsPanel: @Composable () -> Unit = {
            if (activeWorkspacePage == "workspace") Card(modifier = Modifier.fillMaxWidth().then(if (isWideTablet) Modifier.fillMaxHeight() else if (isTabletPortrait) Modifier.fillMaxHeight() else Modifier.height(phoneHashtagsHeight)), shape = RoundedCornerShape(10.dp)) {
                Column(Modifier.fillMaxSize().padding(5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(modifier = Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("HASHTAG", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { clipboardManager.setText(AnnotatedString(meetingKeywords)) }, enabled = meetingKeywords.isNotBlank(), modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Sao chép hashtags", modifier = Modifier.size(20.dp))
                        }
                    }
                    val importantItems = meetingNotes.split("\n").filter { it.isNotBlank() }
                    val hashtagItems = meetingKeywords.split(Regex("\\s+")).filter { it.isNotBlank() }
                    if (hashtagItems.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            hashtagItems.forEach { tag ->
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        val keyword = tag.removePrefix("#").replace("_", " ")
                                        val sourceIndex = importantItems.indexOfFirst { item ->
                                            val generated = "#" + item.trim().replace(Regex("\\s+"), "_")
                                                .replace(Regex("[^\\p{L}\\p{N}_#]"), "")
                                            generated.equals(tag, ignoreCase = true) || item.contains(keyword, ignoreCase = true)
                                        }
                                        if (sourceIndex >= 0) {
                                            val item = importantItems[sourceIndex]
                                            val matchingHighlights = transcriptHighlights.filter { highlight ->
                                                highlight.start >= 0 && highlight.end <= transcriptText.length &&
                                                    transcriptText.substring(highlight.start, highlight.end).trim() == item
                                            }
                                            val occurrence = importantItems.take(sourceIndex + 1).count { it == item } - 1
                                            val sourceRange = matchingHighlights.getOrNull(occurrence.coerceAtLeast(0))
                                            if (sourceRange != null) {
                                                sourcePreviewText = transcriptText.substring(sourceRange.start, sourceRange.end).trim()
                                                transcriptFieldValue = TextFieldValue(
                                                    buildTranscriptAnnotatedString(transcriptText, transcriptHighlights),
                                                    selection = TextRange(sourceRange.start, sourceRange.end)
                                                )
                                            } else {
                                                sourcePreviewText = item
                                            }
                                            mainContentExpanded = false
                                            transcriptExpanded = false
                                            showSourcePreviewDialog = true
                                        }
                                    },
                                    label = { Text(tag, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = meetingKeywords, onValueChange = { markSessionEdited(); meetingKeywords = it },
                        modifier = Modifier.fillMaxWidth().weight(1f), placeholder = { Text("Chọn từ khóa từ nội dung chính, ví dụ #TienDo #ChiPhi…") },
                        textStyle = MaterialTheme.typography.bodySmall,
                        maxLines = 4
                    )
                }
            }
    
    
    }
    val assignSpeakerToRun: (Int, String?) -> Unit = { runStartIndex, newSpeakerId ->
        val run = groupConsecutiveSpeakerSegments(transcriptSegments).firstOrNull { it.startIndex == runStartIndex }
        if (run != null) {
            val updated = transcriptSegments.toMutableList()
            for (index in run.startIndex until run.endExclusive) updated[index] = updated[index].copy(speakerId = newSpeakerId)
            transcriptSegments = updated
            markSessionEdited()
            val audio = selectedAudio
            scope.launch {
                withContext(Dispatchers.IO) {
                    SpeakerProfileStore.recordConfirmedAssignments(context, updated.subList(run.startIndex, run.endExclusive))
                    if (audio != null) saveTranscriptDraft(context, audio, updated)
                }
            }
        }
        speakerMenuForIndex = null
    }

    val transcriptPanel: @Composable () -> Unit = {

            val splitRun = speakerSplitRunStart?.let { start ->
                groupConsecutiveSpeakerSegments(transcriptSegments).firstOrNull { it.startIndex == start }
            }
            if (splitRun != null) {
                AlertDialog(
                    onDismissRequest = {
                        speakerSplitRunStart = null
                        speakerSplitAssignments = emptyMap()
                        speakerSplitMenuIndex = null
                    },
                    title = { Text("Tách lượt thoại") },
                    text = {
                        Column(
                            modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val splitSpeakerIds = (transcriptSpeakerIds + speakerSplitAssignments.values.filterNotNull()).distinct()
                            Text(
                                "Mỗi đoạn ASR có mốc thời gian riêng. Chọn người nói cho từng đoạn để tách cụm đang bị gom chung. Nội dung và thời gian âm thanh được giữ nguyên.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            for (index in splitRun.startIndex until splitRun.endExclusive) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        transcriptSegments[index].text,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(
                                            onClick = { speakerSplitMenuIndex = index },
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                        ) {
                                            Text(
                                                speakerDisplayLabel(speakerSplitAssignments[index], splitSpeakerIds) + "  ▾",
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = speakerSplitMenuIndex == index,
                                            onDismissRequest = { speakerSplitMenuIndex = null }
                                        ) {
                                            splitSpeakerIds.forEach { optionId ->
                                                DropdownMenuItem(
                                                    text = { Text(speakerDisplayLabel(optionId, transcriptSpeakerIds)) },
                                                    onClick = {
                                                        speakerSplitAssignments = speakerSplitAssignments + (index to optionId)
                                                        speakerSplitMenuIndex = null
                                                    }
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text("Tạo người nói mới") },
                                                onClick = {
                                                    speakerSplitAssignments = speakerSplitAssignments +
                                                        (index to "manual-${System.currentTimeMillis()}-$index")
                                                    speakerSplitMenuIndex = null
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Chưa xác định") },
                                                onClick = {
                                                    speakerSplitAssignments = speakerSplitAssignments + (index to null)
                                                    speakerSplitMenuIndex = null
                                                }
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            val segment = transcriptSegments[index]
                                            manualSplitSegmentIndex = index
                                            manualSplitText = segment.text
                                            manualSplitAssignments = listOf(segment.speakerId)
                                            speakerSplitRunStart = null
                                            speakerSplitAssignments = emptyMap()
                                            speakerSplitMenuIndex = null
                                        },
                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) {
                                        Text("Tách nội dung thành lượt nói", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (index < splitRun.endExclusive - 1) Divider()
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val updated = reassignSpeakerSegments(
                                transcriptSegments,
                                (splitRun.startIndex until splitRun.endExclusive).associateWith { speakerSplitAssignments[it] }
                            )
                            transcriptSegments = updated
                            markSessionEdited()
                            val audio = selectedAudio
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    SpeakerProfileStore.recordConfirmedAssignments(
                                        context,
                                        updated.subList(splitRun.startIndex, splitRun.endExclusive)
                                    )
                                    if (audio != null) saveTranscriptDraft(context, audio, updated)
                                }
                            }
                            speakerSplitRunStart = null
                            speakerSplitAssignments = emptyMap()
                            speakerSplitMenuIndex = null
                        }) { Text("Lưu phân tách") }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            speakerSplitRunStart = null
                            speakerSplitAssignments = emptyMap()
                            speakerSplitMenuIndex = null
                        }) { Text("Hủy") }
                    }
                )
            }

            val manualSplitIndex = manualSplitSegmentIndex
            val manualSplitTarget = manualSplitIndex?.let { transcriptSegments.getOrNull(it) }
            if (manualSplitIndex != null && manualSplitTarget != null) {
                val utteranceLines = manualSplitText.lines().map { it.trim() }.filter { it.isNotBlank() }
                AlertDialog(
                    onDismissRequest = {
                        manualSplitSegmentIndex = null
                        manualSplitText = ""
                        manualSplitAssignments = emptyList()
                        manualSplitMenuIndex = null
                    },
                    title = { Text("Tách thủ công lượt nói") },
                    text = {
                        Column(
                            modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Mỗi dòng là một lượt nói. Bạn có thể tách lời nói đan xen hoặc nói chồng lên nhau; các lượt sau khi tách giữ cùng khoảng thời gian audio gốc để không tự đoán ranh giới thời gian.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = manualSplitText,
                                onValueChange = { value ->
                                    manualSplitText = value
                                    val count = value.lines().count { it.isNotBlank() }
                                    manualSplitAssignments = List(count) { index ->
                                        if (index < manualSplitAssignments.size) manualSplitAssignments[index] else manualSplitTarget.speakerId
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 3,
                                maxLines = 8,
                                label = { Text("Nội dung — xuống dòng tại mỗi lượt nói") }
                            )
                            utteranceLines.forEachIndexed { index, line ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(line, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    Box {
                                        TextButton(onClick = { manualSplitMenuIndex = index }) {
                                            Text(speakerDisplayLabel(manualSplitAssignments.getOrNull(index), transcriptSpeakerIds) + " ▾")
                                        }
                                        DropdownMenu(
                                            expanded = manualSplitMenuIndex == index,
                                            onDismissRequest = { manualSplitMenuIndex = null }
                                        ) {
                                            transcriptSpeakerIds.forEach { speakerId ->
                                                DropdownMenuItem(
                                                    text = { Text(speakerDisplayLabel(speakerId, transcriptSpeakerIds)) },
                                                    onClick = {
                                                        manualSplitAssignments = manualSplitAssignments.toMutableList().also {
                                                            while (it.size <= index) it.add(manualSplitTarget.speakerId)
                                                            it[index] = speakerId
                                                        }
                                                        manualSplitMenuIndex = null
                                                    }
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text("Tạo người nói mới") },
                                                onClick = {
                                                    manualSplitAssignments = manualSplitAssignments.toMutableList().also {
                                                        while (it.size <= index) it.add(manualSplitTarget.speakerId)
                                                        it[index] = "manual-${System.currentTimeMillis()}-$index"
                                                    }
                                                    manualSplitMenuIndex = null
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Chưa xác định") },
                                                onClick = {
                                                    manualSplitAssignments = manualSplitAssignments.toMutableList().also {
                                                        while (it.size <= index) it.add(manualSplitTarget.speakerId)
                                                        it[index] = null
                                                    }
                                                    manualSplitMenuIndex = null
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = utteranceLines.size >= 2,
                            onClick = {
                                val replacements = splitTranscriptSegmentIntoUtterances(
                                    manualSplitTarget,
                                    utteranceLines,
                                    utteranceLines.indices.map { if (it < manualSplitAssignments.size) manualSplitAssignments[it] else manualSplitTarget.speakerId }
                                )
                                val updated = transcriptSegments.toMutableList().also { items ->
                                    items.removeAt(manualSplitIndex)
                                    items.addAll(manualSplitIndex, replacements)
                                }
                                transcriptSegments = updated
                                markSessionEdited()
                                val audio = selectedAudio
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        if (audio != null) saveTranscriptDraft(context, audio, updated)
                                    }
                                }
                                manualSplitSegmentIndex = null
                                manualSplitText = ""
                                manualSplitAssignments = emptyList()
                                manualSplitMenuIndex = null
                            }
                        ) { Text("Lưu tách lượt") }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            manualSplitSegmentIndex = null
                            manualSplitText = ""
                            manualSplitAssignments = emptyList()
                            manualSplitMenuIndex = null
                        }) { Text("Hủy") }
                    }
                )
            }

            // The original-transcript window must remain available on the ASR page:
            // that page reports recognition progress/results, while this panel renders
            // the actual normalized text. Hiding it here made successful ASR look blank.
            if (activeWorkspacePage == "workspace" || activeWorkspacePage == "asr") Card(
                modifier = Modifier.fillMaxWidth().then(
                    if (isWideTablet || isTabletPortrait ||
                        (transcriptExpanded && activeWorkspacePage == "workspace")
                    ) Modifier.fillMaxHeight()
                    else Modifier.height(phoneTranscriptHeight)
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(Modifier.fillMaxSize().padding(5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(modifier = Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("ND GỐC", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
                        if (transcriptSegments.isNotEmpty()) {
                            TextButton(onClick = { speakerViewEnabled = !speakerViewEnabled }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 5.dp, vertical = 0.dp)) {
                                Text(if (speakerViewEnabled) "Văn bản gốc" else "Theo người nói", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        IconButton(onClick = {
                            val copyText = if (speakerViewEnabled && transcriptSegments.isNotEmpty()) formatSpeakerLabeledTranscript(transcriptSegments, transcriptSpeakerIds) else transcriptText
                            clipboardManager.setText(AnnotatedString(copyText))
                        }, enabled = transcriptText.isNotBlank(), modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Sao chép nội dung gốc", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { transcriptExpanded = !transcriptExpanded }) {
                            Icon(if (transcriptExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                contentDescription = if (transcriptExpanded) "Thu nhỏ nội dung gốc" else "Phóng lớn nội dung gốc")
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        FilterChip(selected = activeMarkupTool == "highlight", onClick = { activeMarkupTool = "highlight" }, label = { Text("Highlight") })
                        IconButton(onClick = { activeMarkupTool = "pencil" }, modifier = Modifier.size(38.dp)) {
                            Text("abc", style = MaterialTheme.typography.labelLarge,
                                textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough,
                                color = if (activeMarkupTool == "pencil") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = {
                            activeMarkupTool = "note"
                            selectedTranscriptText = ""
                        }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.Edit, contentDescription = "Chọn đoạn để ghi chú",
                                tint = if (activeMarkupTool == "note") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = {
                            val previous = markupUndoStack.lastOrNull()
                            if (previous != null) {
                                markupRedoStack = (markupRedoStack + currentMarkupSnapshot()).takeLast(30)
                                transcriptHighlights = previous.highlights
                                meetingNotes = previous.importantContent
                                deletedAnnotationIds = previous.deletedIds
                                markupUndoStack = markupUndoStack.dropLast(1)
                                transcriptFieldValue = TextFieldValue(buildTranscriptAnnotatedString(transcriptText, transcriptHighlights))
                                selectedTranscriptText = ""
                                markSessionEdited()
                            }
                        }, enabled = markupUndoStack.isNotEmpty(), modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.Undo, contentDescription = "Hoàn tác thao tác đánh dấu")
                        }
                        IconButton(onClick = {
                            val next = markupRedoStack.lastOrNull()
                            if (next != null) {
                                markupUndoStack = (markupUndoStack + currentMarkupSnapshot()).takeLast(30)
                                transcriptHighlights = next.highlights
                                meetingNotes = next.importantContent
                                deletedAnnotationIds = next.deletedIds
                                markupRedoStack = markupRedoStack.dropLast(1)
                                transcriptFieldValue = TextFieldValue(buildTranscriptAnnotatedString(transcriptText, transcriptHighlights))
                                selectedTranscriptText = ""
                                markSessionEdited()
                            }
                        }, enabled = markupRedoStack.isNotEmpty(), modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.Redo, contentDescription = "Làm lại thao tác đánh dấu")
                        }
                        IconButton(onClick = { fingerMarkupEnabled = !fingerMarkupEnabled }, modifier = Modifier.size(38.dp)) {
                            Icon(
                                if (fingerMarkupEnabled) Icons.Default.TouchApp else Icons.Default.Create,
                                contentDescription = if (fingerMarkupEnabled) "Đang dùng ngón tay; nhấn để chuyển sang S Pen" else "Đang dùng S Pen; nhấn để chuyển sang ngón tay",
                                tint = if (fingerMarkupEnabled) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF2E7D32)
                            )
                        }
                        listOf("#55B86A", "#3988E8", "#E65B5B", "#E8C547", "#9B72CF").forEach { hex ->
                            val swatch = Color(android.graphics.Color.parseColor(hex))
                            IconButton(onClick = { selectedHighlightColor = hex; activeMarkupTool = "highlight" }, modifier = Modifier.size(30.dp)) {
                                Box(Modifier.size(if (selectedHighlightColor == hex && activeMarkupTool == "highlight") 23.dp else 18.dp).background(swatch, CircleShape))
                            }
                        }
                    }
                    if (transcriptText.isBlank()) {                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Ghi âm hoặc chọn file, sau đó nhấn ASR", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        if (speakerViewEnabled && transcriptSegments.isNotEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp)).padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "Nhãn tự động có thể sai. Khi bạn sửa nhãn, các đoạn đủ dài và rõ sẽ được dùng để học hồ sơ giọng nói trên máy; chỉ lưu vector giọng, không lưu thêm âm thanh.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                groupConsecutiveSpeakerSegments(transcriptSegments).forEach { run ->
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            TextButton(
                                                onClick = { speakerMenuForIndex = run.startIndex },
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                            ) {
                                                Text(
                                                    speakerDisplayLabel(run.speakerId, transcriptSpeakerIds) + "  ▾",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (run.speakerId != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = speakerMenuForIndex == run.startIndex,
                                                onDismissRequest = { speakerMenuForIndex = null }
                                            ) {
                                                transcriptSpeakerIds.forEach { optionId ->
                                                    DropdownMenuItem(
                                                        text = { Text(speakerDisplayLabel(optionId, transcriptSpeakerIds)) },
                                                        onClick = { assignSpeakerToRun(run.startIndex, optionId) }
                                                    )
                                                }
                                                DropdownMenuItem(
                                                    text = { Text("Tạo người nói mới") },
                                                    onClick = { assignSpeakerToRun(run.startIndex, "manual-${System.currentTimeMillis()}") }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Tách thủ công theo lượt nói") },
                                                    onClick = {
                                                        val segment = transcriptSegments.getOrNull(run.startIndex)
                                                        if (segment != null) {
                                                            manualSplitSegmentIndex = run.startIndex
                                                            manualSplitText = segment.text
                                                            manualSplitAssignments = listOf(segment.speakerId)
                                                            speakerMenuForIndex = null
                                                        }
                                                    }
                                                )
                                                if (run.speakerId != null) {
                                                    DropdownMenuItem(
                                                        text = { Text("Chưa xác định") },
                                                        onClick = { assignSpeakerToRun(run.startIndex, null) }
                                                    )
                                                }
                                                if (run.endExclusive - run.startIndex > 1) {
                                                    Divider()
                                                    DropdownMenuItem(
                                                        text = { Text("Tách lượt thoại") },
                                                        onClick = {
                                                            speakerSplitRunStart = run.startIndex
                                                            speakerSplitAssignments = (run.startIndex until run.endExclusive)
                                                                .associateWith { transcriptSegments[it].speakerId }
                                                            speakerSplitMenuIndex = null
                                                            speakerMenuForIndex = null
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                        for (index in run.startIndex until run.endExclusive) {
                                            Text(transcriptSegments[index].text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                }
                            }
                        } else {
                        Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = 160.dp)) {
                            // Preserve BasicTextField selection while giving every note marker
                            // its own real Compose click target.
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            val markerTargets = remember(transcriptText, personalReviewNotes, transcriptTextLayout) {
                                val layout = transcriptTextLayout
                                if (layout == null) emptyList() else {
                                    val anchors = resolvePersonalNoteAnchors(transcriptText, personalReviewNotes).sortedBy { it.second }
                                    // Layout is source-only: no synthetic marker characters.
                                    anchors.mapNotNull { (note, anchorEnd) ->
                                        val glyphOffset = (anchorEnd - 1).coerceIn(0, (layout.layoutInput.text.length - 1).coerceAtLeast(0))
                                        val glyph = if (layout.layoutInput.text.isNotEmpty()) layout.getBoundingBox(glyphOffset) else null
                                        glyph?.let { Triple(note, it.right, it.top) }
                                    }
                                }
                            }
                            Box(Modifier.fillMaxWidth().wrapContentHeight()) {
                                Text(
                                        text = buildTranscriptAnnotatedString(transcriptText, transcriptHighlights),
                                        modifier = Modifier.fillMaxWidth().wrapContentHeight()
                                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                                        .padding(start = 8.dp, top = 6.dp, end = 6.dp, bottom = 6.dp)
                                        .pointerInput(activeMarkupTool, selectedHighlightColor, fingerMarkupEnabled, personalReviewNotes, transcriptText, transcriptTextLayout) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                                                val isStylus = down.type == PointerType.Stylus
                                                // Keep ordinary touch scrolling native. Markup is entered only
                                                // after a deliberate long-press for BOTH touch and S Pen, so
                                                // a normal drag can always be claimed by verticalScroll.
                                                val isEnabledFinger = down.type == PointerType.Touch &&
                                                    (fingerMarkupEnabled || activeMarkupTool == "note")
                                                if (!isStylus && !isEnabledFinger) return@awaitEachGesture
                                                val layout = transcriptTextLayout ?: return@awaitEachGesture
                                                val pointerId = down.id
                                                val markDown = awaitLongPressOrCancellation(pointerId)
                                                    ?: return@awaitEachGesture
                                                val mapping = TranscriptNoteMarkerTransformation(personalReviewNotes, markerTransparent = true)
                                                    .filter(AnnotatedString(transcriptText)).offsetMapping
                                                val startOffset = mapping.transformedToOriginal(
                                                    layout.getOffsetForPosition(markDown.position).coerceIn(0, layout.layoutInput.text.length)
                                                ).coerceIn(0, transcriptText.length)
                                                var endOffset = startOffset
                                                while (true) {
                                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                                    endOffset = mapping.transformedToOriginal(
                                                        layout.getOffsetForPosition(change.position).coerceIn(0, layout.layoutInput.text.length)
                                                    ).coerceIn(0, transcriptText.length)
                                                    change.consume()
                                                    if (!change.pressed) break
                                                }
                                                val rawStart = minOf(startOffset, endOffset)
                                                val rawEnd = maxOf(startOffset, endOffset)
                                                val snapped = snapTranscriptSelectionToWords(transcriptText, rawStart, rawEnd)
                                                if (snapped != null) {
                                                    val start = snapped.first
                                                    val end = snapped.last + 1
                                                    markSessionEdited()
                                                    if (activeMarkupTool == "note") {
                                                        selectedTranscriptText = transcriptText.substring(start, end)
                                                        transcriptFieldValue = TextFieldValue(
                                                            buildTranscriptAnnotatedString(transcriptText, transcriptHighlights),
                                                            selection = TextRange(start, end)
                                                        )
                                                        reviewNoteDraft = ""
                                                        editingReviewNoteId = null
                                                        showReviewDialog = true
                                                    } else {
                                                        saveMarkupUndo()
                                                        val previousMarkupIds = transcriptHighlights.map { it.id }.toSet()
                                                        val erased = transcriptHighlights.filter { it.start < end && it.end > start }
                                                        transcriptHighlights = eraseMarkupRange(transcriptHighlights, start, end)
                                                        if (erased.isEmpty()) {
                                                            if (activeMarkupTool == "pencil") {
                                                                transcriptHighlights = mergeAdjacentMarkupRanges(
                                                                    transcriptHighlights, TranscriptHighlight(start, end, "__STRIKE__", newNoteItemId()), transcriptText
                                                                )
                                                            } else {
                                                                transcriptHighlights = mergeAdjacentMarkupRanges(
                                                                    transcriptHighlights, TranscriptHighlight(start, end, selectedHighlightColor, newNoteItemId()), transcriptText
                                                                )
                                                            }
                                                        }
                                                        deletedAnnotationIds = deletedAnnotationIds + previousMarkupIds - transcriptHighlights.map { it.id }.toSet()
                                                        // NDQT is a projection of the surviving highlight ranges, not a list
                                                        // of whole old quotes to delete. Rebuild it after a partial recolor/erase
                                                        // so the uncovered fragments keep their own color and text.
                                                        meetingNotes = transcriptHighlights
                                                            .asSequence()
                                                            .filter { it.colorHex != "__STRIKE__" && it.start >= 0 && it.end <= transcriptText.length && it.end > it.start }
                                                            .sortedWith(compareBy<TranscriptHighlight> { it.start }.thenBy { it.end })
                                                            .map { transcriptText.substring(it.start, it.end).trim().replace(Regex("\\s+"), " ") }
                                                            .filter { it.isNotBlank() }
                                                            .joinToString("\n")
                                                    }
                                                    if (activeMarkupTool != "note") {
                                                        selectedTranscriptText = ""
                                                        transcriptFieldValue = TextFieldValue(
                                                            buildTranscriptAnnotatedString(transcriptText, transcriptHighlights),
                                                            selection = TextRange(start)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        ,
                                        style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                        onTextLayout = {
                                            transcriptTextLayout = it
                                            ActivityLog.record(
                                                context, "UI", "transcript_text_layout",
                                                details = mapOf(
                                                    "widthPx" to it.size.width,
                                                    "heightPx" to it.size.height,
                                                    "lineCount" to it.lineCount,
                                                    "textChars" to transcriptText.length
                                                )
                                            )
                                        }
                                    )
                                markerTargets.forEach { target ->
                                    Box(
                                        modifier = Modifier
                                            .offset(x = (8f + target.second / density - 18f).dp, y = (6f + target.third / density - 18f).dp)
                                            .size(36.dp)
                                            .clickable { personalNotePreview = target.first },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("▲", color = Color(0xFFE0A52B), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            }
                        }
                        }
    
                    }
                }
            }
    
    

    }

    Column(
        modifier = Modifier.fillMaxWidth().fillMaxSize().statusBarsPadding().padding(horizontal = if (isWideTablet || isTabletPortrait) 8.dp else 2.dp, vertical = 4.dp)
            ,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(onClick = {
                scope.launch {
                    val currentAudio = selectedAudio
                    var saveError: Exception? = null
                    if (currentAudio != null && workspaceLoadedFor == currentAudio.uri.toString()) {
                        try {
                            withContext(Dispatchers.IO) {
                                saveMeetingWorkspace(context, currentAudio.uri.toString(),
                                    MeetingWorkspace(meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations, personalReviewNotes, transcriptHighlights, deletedAnnotationIds))
                                if (transcriptSegments.isNotEmpty()) saveTranscriptDraft(context, currentAudio, transcriptSegments)
                            }
                        } catch (error: Exception) {
                            saveError = error
                        }
                    }
                    try {
                        savedMeetingSessions = withContext(Dispatchers.IO) { listSavedMeetingSessions(context) }
                    } catch (error: Exception) {
                        if (saveError == null) saveError = error
                    }
                    if (saveError != null) {
                        transcriptError = "Không lưu hoặc tải được danh sách phiên họp: ${saveError.localizedMessage ?: saveError.javaClass.simpleName}"
                    }
                    // Always expose the catalogue, even when saving the current workspace fails.
                    showSavedMeetingsDialog = true
                }
            }) {
                Icon(Icons.Default.GraphicEq, contentDescription = "Danh sách cuộc họp")
            }
            Text("Mnote", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            if (selectedAudio != null) {
                Text(
                    meetingTitle.ifBlank { "Chưa đặt tên" },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (selectedAudio != null && !isRecording && !isRecordingPaused) {
                IconButton(onClick = {
                    renameMeetingDraft = meetingTitle
                    showRenameMeetingDialog = true
                }) {
                    Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Đổi tên cuộc họp")
                }
            }
            if (isRecording) Text("● REC", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                IconButton(onClick = { showAppMenu = true }) {
                    Text("☰", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
                DropdownMenu(expanded = showAppMenu, onDismissRequest = { showAppMenu = false }) {
                    DropdownMenuItem(text = { Text("Làm việc") }, onClick = { showAppMenu = false; activeWorkspacePage = "workspace" })
                    DropdownMenuItem(text = { Text("Ghi âm & ASR") }, onClick = { showAppMenu = false; activeWorkspacePage = "asr" })
                    DropdownMenuItem(text = { Text("Học ASR") }, onClick = { showAppMenu = false; activeWorkspacePage = "learning" })
                    DropdownMenuItem(text = { Text("Nhật ký hoạt động") }, onClick = { showAppMenu = false; activeWorkspacePage = "logs" })
                    Divider()
                    DropdownMenuItem(text = { Text("Kho khóa / Recovery Key") }, onClick = { showAppMenu = false; showVaultDialog = true })
                    DropdownMenuItem(text = { Text("OneDrive và đồng bộ") }, onClick = { showAppMenu = false; showOneDriveDialog = true })
                    DropdownMenuItem(text = { Text("Offline / quyền riêng tư") }, onClick = { showAppMenu = false; showPrivacyDialog = true })
                    DropdownMenuItem(text = { Text("Chọn thư mục lưu Music") }, onClick = { showAppMenu = false; musicFolderPicker.launch(publicStorageTree) })
                    DropdownMenuItem(
                        enabled = false,
                        text = { Text(publicStorageStatus ?: "Chưa có thông tin lưu trữ", style = MaterialTheme.typography.labelSmall) },
                        onClick = {}
                    )
                }
            }
            if (isRecording || isRecordingPaused) {
                IconButton(onClick = {
                    if (isRecording) {
                        isRecordingPaused = pauseRecording()
                        isRecording = !isRecordingPaused
                        if (!isRecordingPaused) recordingError = "Không thể tạm dừng ghi âm."
                    } else {
                        isRecording = resumeRecording()
                        if (isRecording) isRecordingPaused = false else recordingError = "Không thể tiếp tục cuộc họp."
                    }
                }, enabled = !isRecognizing) {
                    Icon(if (isRecording) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (isRecording) "Tạm dừng ghi âm" else "Tiếp tục ghi âm")
                }
                IconButton(onClick = {
                    scope.launch {
                        selectedAudio = stopRecording()
                        isRecording = false
                        isRecordingPaused = false
                        recordingStartedAtElapsed = null
                        if (selectedAudio == null) recordingError = "Bản ghi không thể hoàn tất."
                    }
                }, enabled = !isRecognizing) { Icon(Icons.Default.Stop, contentDescription = "Kết thúc phiên ghi âm") }
            } else {
                IconButton(onClick = { microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO) }, enabled = !isRecognizing) {
                    Icon(Icons.Default.Mic, contentDescription = "Bắt đầu ghi âm")
                }
            }
            IconButton(onClick = { audioPicker.launch(arrayOf("audio/*")) }, enabled = !isRecording && !isRecordingPaused && !isRecognizing) {
                Icon(Icons.Default.AudioFile, contentDescription = "Chọn tệp âm thanh")
            }
            IconButton(onClick = {
                val audio = selectedAudio ?: return@IconButton
                playbackError = null
                try {
                    val current = mediaPlayer
                    if (current?.isPlaying == true) { current.pause(); isPlaying = false }
                    else if (current != null) { current.start(); isPlaying = true }
                    else {
                        isPreparingAudio = true
                        val player = MediaPlayer()
                        player.setDataSource(context, audio.uri)
                        player.setOnPreparedListener { prepared ->
                            playbackDuration = prepared.duration.coerceAtLeast(0); playbackPosition = 0
                            isPreparingAudio = false; prepared.start(); isPlaying = true
                        }
                        player.setOnCompletionListener { completed ->
                            isPlaying = false; playbackPosition = completed.duration.coerceAtLeast(0); completed.seekTo(0)
                        }
                        player.setOnErrorListener { _, _, _ -> isPreparingAudio = false; isPlaying = false; playbackError = "Không phát được audio."; true }
                        mediaPlayer = player; player.prepareAsync()
                    }
                } catch (error: Exception) { isPreparingAudio = false; playbackError = error.localizedMessage ?: "Không mở được audio." }
            }, enabled = selectedAudio != null && !isRecording && !isRecordingPaused && !isPreparingAudio) {
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Nghe lại")
            }
            IconButton(onClick = {
                val audio = selectedAudio ?: return@IconButton
                val asrOperationId = ActivityLog.newOperationId()
                val asrStartedAt = SystemClock.elapsedRealtime()
                ActivityLog.record(
                    context, "ASR", "started", operationId = asrOperationId,
                    details = mapOf(
                        "uriScheme" to audio.uri.scheme,
                        "fileExt" to audio.name.substringAfterLast('.', "").lowercase(Locale.US),
                        "bytes" to (audio.sizeBytes ?: 0L),
                        "model" to "Gipformer"
                    )
                )
                val targetAudioUri = audio.uri.toString()
                val previousTranscript = transcriptText
                val previousHighlights = transcriptHighlights.toList()
                val previousPersonalNotes = personalReviewNotes.toList()
                // Invalidate any slower initial draft restore before it can replace this ASR result.
                transcriptLoadGeneration++
                // A deliberate new ASR pass on a previously deleted audio URI
                // creates a fresh local note; keep the old Vault tombstone identity.
                DeletedSessionStore.reviveForFreshAsr(context, audio.uri.toString())
                AsrProcessingService.start(context)
                taskScope.launch {
                    isRecognizing = true; asrProgress = 0f; transcriptError = null
                    // Keep the last successful transcript and its annotations visible while
                    // the new offline ASR pass runs. A failed/cancelled pass must not erase them.
                    transcriptStatus = "Đang chuẩn bị mô hình nhận dạng offline…"
                    try {
                        val input = withContext(Dispatchers.IO) {
                            if (audio.uri.scheme == "file") FileInputStream(File(audio.uri.path ?: error("Không đọc được bản ghi.")))
                            else context.contentResolver.openInputStream(audio.uri) ?: error("Không mở được tệp audio.")
                        }
                        val result = input.use { stream ->
                            asrEngine.transcribe(stream, "audio/*") { value ->
                                AsrProcessingService.update(context, value)
                                scope.launch(Dispatchers.Main) {
                                    asrProgress = value.coerceIn(0f, 1f)
                                    if (selectedAudio?.uri?.toString() == targetAudioUri) {
                                        transcriptStatus = if (value <= 0.20f) {
                                            "Đang tải/kiểm tra mô hình ASR trên thiết bị…"
                                        } else {
                                            "Đang nhận dạng offline…"
                                        }
                                    }
                                }
                            }
                        }
                        val regeneratedText = formatTranscriptSegments(result.segments)
                        if (regeneratedText.isBlank()) {
                            ActivityLog.record(
                                context, "ASR", "completed_empty", "WARN", asrOperationId,
                                details = mapOf(
                                    "segmentCount" to result.segments.size,
                                    "durationMs" to (SystemClock.elapsedRealtime() - asrStartedAt)
                                )
                            )
                            // An empty first pass is a failure too: never persist an empty draft.
                            transcriptError = if (previousTranscript.isNotBlank()) {
                                "ASR không tạo được văn bản. Transcript và chú thích đã có được giữ nguyên."
                            } else {
                                "ASR không tạo được văn bản. Không lưu transcript rỗng; hãy kiểm tra tệp âm thanh và thử lại."
                            }
                            transcriptStatus = "Chưa có kết quả nhận dạng hợp lệ."
                        } else {
                            val rebasedHighlights = reanchorTranscriptHighlights(
                                previousTranscript, regeneratedText, previousHighlights
                            )
                            val rebasedPersonalNotes = reanchorPersonalReviewNotes(
                                previousTranscript, regeneratedText, previousPersonalNotes
                            )
                            if (selectedAudio?.uri?.toString() == targetAudioUri) {
                                markSessionEdited()
                                transcriptHighlights = rebasedHighlights
                                personalReviewNotes = rebasedPersonalNotes
                                transcriptSegments = result.segments
                                transcriptFieldValue = TextFieldValue(buildTranscriptAnnotatedString(regeneratedText, rebasedHighlights))
                                withContext(Dispatchers.IO) {
                                    saveTranscriptDraft(context, audio, result.segments)
                                    saveMeetingWorkspace(
                                        context, targetAudioUri,
                                        MeetingWorkspace(
                                            meetingTitle, meetingNotes, meetingKeywords, timedNotes,
                                            segmentAnnotations, personalReviewNotes, transcriptHighlights, deletedAnnotationIds
                                        )
                                    )
                                    listSavedMeetingSessions(context)
                                }.also { sessions -> savedMeetingSessions = sessions }
                                transcriptStatus = if (result.segments.isEmpty()) "Không nhận ra lời nói rõ ràng."
                                    else "Hoàn tất · ${result.segments.size} đoạn"
                                ActivityLog.record(
                                    context, "ASR", "completed", "OK", asrOperationId,
                                    details = mapOf(
                                        "segmentCount" to result.segments.size,
                                        "textChars" to regeneratedText.length,
                                        "durationMs" to (SystemClock.elapsedRealtime() - asrStartedAt)
                                    )
                                )
                            } else {
                                // The user switched meetings while ASR was running. Persist
                                // the result against its original audio/workspace, never the
                                // currently displayed meeting.
                                withContext(Dispatchers.IO) {
                                    saveTranscriptDraft(context, audio, result.segments)
                                    val oldWorkspace = loadMeetingWorkspace(context, targetAudioUri)
                                    saveMeetingWorkspace(
                                        context, targetAudioUri,
                                        oldWorkspace.copy(
                                            transcriptHighlights = rebasedHighlights,
                                            personalReviewNotes = rebasedPersonalNotes
                                        )
                                    )
                                }
                                ActivityLog.record(
                                    context, "ASR", "result_saved_for_previous_session", "WARN", asrOperationId,
                                    details = mapOf(
                                        "segmentCount" to result.segments.size,
                                        "textChars" to regeneratedText.length,
                                        "durationMs" to (SystemClock.elapsedRealtime() - asrStartedAt)
                                    )
                                )
                            }
                        }
                    } catch (error: Exception) {
                        ActivityLog.record(
                            context, "ASR", "failed", "ERROR", asrOperationId,
                            details = mapOf("durationMs" to (SystemClock.elapsedRealtime() - asrStartedAt)),
                            error = error
                        )
                        transcriptError = error.localizedMessage ?: "Nhận dạng thất bại."
                        transcriptStatus = "ASR thất bại; giữ nguyên transcript và chú thích đã lưu."
                    } finally {
                        AsrProcessingService.stop(context)
                        isRecognizing = false
                    }
                }
            }, modifier = Modifier.widthIn(min = 64.dp), enabled = selectedAudio != null && !isRecording && !isRecordingPaused && !isRecognizing) {
                Text("ASR", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, softWrap = false)
            }
            IconButton(onClick = {
                val audio = selectedAudio ?: return@IconButton
                val ranges = resolveAudioExcerptRanges(meetingNotes, transcriptText, transcriptHighlights, transcriptSegments)
                if (ranges.isEmpty()) audioExcerptStatus = "Chưa xác định được timestamp cho nội dung chính. Hãy chạy ASR và highlight đoạn nguồn trước."
                else {
                    pendingAudioExcerptRanges = ranges; audioExcerptStatus = null
                    audioExcerptExporter.launch("MeetingNote_NoI_Dung_Chinh.m4a")
                }
            }, enabled = selectedAudio != null && !isRecording && !isRecordingPaused && meetingNotes.isNotBlank() && !isRecognizing) {
                Icon(Icons.Default.Save, contentDescription = "Tạo bản âm thanh nội dung chính")
            }
        }
        if (activeWorkspacePage == "asr") {
            Card(modifier = Modifier.fillMaxWidth().height(if (isCompactPhone) (phoneWorkspaceHeight * 0.25f).coerceAtLeast(100.dp) else 170.dp), shape = RoundedCornerShape(10.dp)) {
                Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("GHI ÂM & NHẬN DẠNG", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(selectedAudio?.name ?: "Chưa chọn bản ghi âm", style = MaterialTheme.typography.bodyMedium)
                    Text(transcriptStatus ?: "Chọn bản ghi hoặc ghi âm mới, sau đó nhấn ASR trên thanh công cụ.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (transcriptSegments.isNotEmpty()) {
                        Text("Đã có ${transcriptSegments.size} đoạn transcript", style = MaterialTheme.typography.labelLarge)
                        OutlinedButton(onClick = { activeWorkspacePage = "learning" }) { Text("Mở Học ASR") }
                    }
                    transcriptError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (isRecognizing) LinearProgressIndicator(progress = { asrProgress }, modifier = Modifier.fillMaxWidth())
        recordingError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
        transcriptError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
        playbackError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
        audioExcerptStatus?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall) }

    if (activeWorkspacePage == "workspace" && isWideTablet) {
        Row(Modifier.fillMaxWidth().heightIn(min = 360.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(0.65f).fillMaxHeight()) { transcriptPanel() }
            Column(Modifier.weight(0.35f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(0.68f).fillMaxWidth()) { importantPanel() }
                Box(Modifier.weight(0.32f).fillMaxWidth()) { hashtagsPanel() }
            }
        }
    } else if (isTabletPortrait && activeWorkspacePage == "workspace") {
        Column(Modifier.fillMaxWidth().heightIn(min = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(0.48f).fillMaxWidth()) { transcriptPanel() }
            Box(Modifier.weight(0.34f).fillMaxWidth()) { importantPanel() }
            Box(Modifier.weight(0.18f).fillMaxWidth()) { hashtagsPanel() }
        }
    } else if (activeWorkspacePage != "learning" && activeWorkspacePage != "logs") {
        if (transcriptExpanded && activeWorkspacePage == "workspace") {
            // Fullscreen ND GỐC takes all remaining workspace height; hide the
            // NDQT and hashtag panels until the user taps the restore control.
            Box(Modifier.weight(1f).fillMaxWidth()) { transcriptPanel() }
        } else {
            transcriptPanel()
            importantPanel()
            hashtagsPanel()
        }
    }

    if (activeWorkspacePage == "logs") {
        ActivityLogPanel(context)
    }

    if (activeWorkspacePage == "learning") {
        Card(modifier = Modifier.fillMaxWidth().height(560.dp), shape = RoundedCornerShape(10.dp)) {
            Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ĐỐI CHIẾU ASR", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (transcriptSegments.any { !it.rawText.isNullOrBlank() }) {
                        TextButton(onClick = { showRawAsrDialog = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                            Text("ASR thô", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    IconButton(
                        onClick = {
                            val comparison = transcriptSegments.mapIndexed { index, segment ->
                                buildString {
                                    append("Đoạn ").append(index + 1).append(" (")
                                        .append(segment.startMs / 1000).append("s–").append(segment.endMs / 1000).append("s)")
                                    append("\nĐã chuẩn hóa: ").append(segment.text)
                                    segment.rawText?.takeIf { it.isNotBlank() }?.let { append("\nASR thô: ").append(it) }
                                }
                            }.joinToString("\n\n")
                            clipboardManager.setText(AnnotatedString(comparison))
                        },
                        enabled = transcriptSegments.isNotEmpty(),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Sao chép đối chiếu ASR", modifier = Modifier.size(20.dp))
                    }
                }
                Text("ASR thô được giữ riêng; transcript chuẩn hóa không bị ghi đè khi xem đối chiếu.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "Bộ nhớ học trên thiết bị: " + learnedPhrases.size + " quy tắc · tự áp dụng sau 2 lần xác nhận giống nhau.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (transcriptSegments.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Chưa có kết quả ASR. Hãy chạy nhận dạng trước.", style = MaterialTheme.typography.bodySmall) }
                } else {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        transcriptSegments.forEachIndexed { index, segment ->
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Đoạn " + (index + 1) + " · " + (segment.startMs / 1000) + "s–" + (segment.endMs / 1000) + "s", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                    Text("Đã chuẩn hóa: " + segment.text, style = MaterialTheme.typography.bodyMedium)
                                    if (!segment.rawText.isNullOrBlank()) {
                                        Text("ASR thô: " + segment.rawText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        TextButton(
                                            onClick = {
                                                learningSegmentIndex = index
                                                learningSegmentTextDraft = segment.text
                                                learningSourceDraft = ""
                                                learningReplacementDraft = ""
                                                showLearningDialog = true
                                            },
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                        ) { Text("Dạy Mnote từ đoạn này", style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                        }
                        if (learnedPhrases.isNotEmpty()) {
                            Divider()
                            Text("BỘ NHỚ HỌC CỤC BỘ", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            learnedPhrases.forEach { learned ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = learned.enabled,
                                        onCheckedChange = { enabled ->
                                            scope.launch(Dispatchers.IO) {
                                                val updated = AsrLearningStore.setEnabled(context, learned.source, enabled)
                                                withContext(Dispatchers.Main) { learnedPhrases = updated }
                                            }
                                        }
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(learned.source + " → " + learned.replacement, style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            if (learned.confirmations >= 2) "Đã xác nhận " + learned.confirmations + " lần · tự áp dụng" else "Mới ghi nhận 1 lần · chưa tự áp dụng",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            val updated = AsrLearningStore.delete(context, learned.source)
                                            withContext(Dispatchers.Main) { learnedPhrases = updated }
                                        }
                                    }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "Xóa quy tắc học", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    }

    // Match build #700: floating controls are siblings of the scrollable
    // workspace Column, so they stay pinned to the screen instead of collapsing
    // inside its unbounded vertical-scroll content.
    AnimatedVisibility(
        visible = showRecordReminder && !isRecording && !isRecordingPaused,
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
        enter = fadeIn() + scaleIn(initialScale = 0.72f),
        exit = shrinkOut() + fadeOut()
    ) {
        Surface(
            modifier = Modifier.size(112.dp).clickable {
                if (!isRecognizing) microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO)
            },
            shape = CircleShape,
            color = Color(0xFFE53935),
            contentColor = Color.White,
            shadowElevation = 12.dp,
            tonalElevation = 4.dp
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.Mic, contentDescription = "Bắt đầu ghi âm", modifier = Modifier.size(38.dp))
                Text("GHI ÂM", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
        }
    }
    if (showLearningDialog) {
        AlertDialog(
            onDismissRequest = { showLearningDialog = false },
            title = { Text("Dạy Mnote nhận dạng đúng") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Bạn có thể sửa nội dung đoạn ngay tại đây. Nếu muốn Mnote ghi nhớ một lỗi nhận dạng để dùng lần sau, nhập thêm cặp cụm sai/đúng bên dưới. Bộ nhớ học chỉ nằm trên thiết bị.")
                    OutlinedTextField(
                        value = learningSegmentTextDraft,
                        onValueChange = { learningSegmentTextDraft = it },
                        label = { Text("Nội dung đoạn sau khi sửa") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 5
                    )
                    Divider()
                    OutlinedTextField(
                        value = learningSourceDraft,
                        onValueChange = { learningSourceDraft = it },
                        label = { Text("Cụm ASR nhận sai") },
                        placeholder = { Text("Ví dụ: TIME CD") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 1
                    )
                    OutlinedTextField(
                        value = learningReplacementDraft,
                        onValueChange = { learningReplacementDraft = it },
                        label = { Text("Cụm đúng") },
                        placeholder = { Text("Ví dụ: Time City") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 1
                    )
                    Text("Chỉ nhập cặp sai/đúng nếu muốn dạy Mnote. Lần đầu ghi nhận; lần xác nhận thứ hai mới tự áp dụng. Nên chọn cụm ngắn, không nhập cả đoạn.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = learningSegmentTextDraft.isNotBlank() &&
                        (learningSourceDraft.isBlank() && learningReplacementDraft.isBlank() ||
                            learningSourceDraft.isNotBlank() && learningReplacementDraft.isNotBlank() &&
                            !learningSourceDraft.trim().equals(learningReplacementDraft.trim(), ignoreCase = true)),
                    onClick = {
                        val source = learningSourceDraft.trim()
                        val replacement = learningReplacementDraft.trim()
                        val segmentIndex = learningSegmentIndex
                        val correctedSegments = if (segmentIndex != null && segmentIndex in transcriptSegments.indices) {
                            transcriptSegments.toMutableList().also { items ->
                                items[segmentIndex] = items[segmentIndex].copy(text = learningSegmentTextDraft.trim())
                            }
                        } else transcriptSegments
                        val segmentChanged = correctedSegments != transcriptSegments
                        if (segmentChanged) {
                            markSessionEdited()
                            transcriptSegments = correctedSegments
                        }
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    val audio = selectedAudio
                                    if (segmentChanged && audio != null) saveTranscriptDraft(context, audio, correctedSegments)
                                    if (source.isNotBlank() && replacement.isNotBlank()) {
                                        AsrLearningStore.recordCorrection(context, source, replacement)
                                    } else {
                                        AsrLearningStore.load(context)
                                    }
                                }
                            }.onSuccess { updated ->
                                learnedPhrases = updated
                                learningSourceDraft = ""
                                learningReplacementDraft = ""
                                learningSegmentIndex = null
                                showLearningDialog = false
                            }.onFailure { error ->
                                transcriptError = error.localizedMessage ?: "Không lưu được nội dung sửa hoặc bài học."
                            }
                        }
                    }
                ) { Text("Lưu bài học") }
            },
            dismissButton = { TextButton(onClick = { showLearningDialog = false; learningSegmentIndex = null }) { Text("Hủy") } }
        )
    }

    if (showRawAsrDialog) {
        AlertDialog(
            onDismissRequest = { showRawAsrDialog = false },
            title = { Text("Kết quả ASR thô · chưa chuẩn hóa") },
            text = {
                val raw = transcriptSegments.mapNotNull { it.rawText?.takeIf(String::isNotBlank) }.joinToString(" ")
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(if (raw.isBlank()) "Phiên này chưa lưu kết quả ASR thô. Hãy chạy ASR trên bản APK mới để xem." else raw)
                    Text("Nội dung này chỉ dùng để kiểm tra lỗi nhận dạng trên thiết bị; bản transcript đã chuẩn hóa không bị thay đổi.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        val raw = transcriptSegments.mapNotNull { it.rawText?.takeIf(String::isNotBlank) }.joinToString(" ")
                        if (raw.isNotBlank()) clipboardManager.setText(AnnotatedString(raw))
                    }) { Text("Sao chép") }
                    TextButton(onClick = { showRawAsrDialog = false }) { Text("Đóng") }
                }
            }
        )
    }

    if (showSourcePreviewDialog) {
        AlertDialog(
            onDismissRequest = { showSourcePreviewDialog = false },
            title = { Text("Đoạn gốc đã highlight") },
            text = { Text(sourcePreviewText, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = { showSourcePreviewDialog = false }) { Text("Đóng") }
            }
        )
    }

    personalNotePreview?.let { note ->
        AlertDialog(onDismissRequest = { personalNotePreview = null },
            title = { Text("Ghi chú tại nội dung gốc") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Đoạn được đánh dấu", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(note.quote, style = MaterialTheme.typography.bodyMedium)
                Text("Ghi chú", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(note.note, style = MaterialTheme.typography.bodyMedium)
            } },
            confirmButton = { TextButton(onClick = { personalNotePreview = null }) { Text("Đóng") } },
            dismissButton = { TextButton(onClick = { notePendingDeletion = note }) { Text("Xóa ghi chú") } })
    }

    notePendingDeletion?.let { note ->
        AlertDialog(
            onDismissRequest = { notePendingDeletion = null },
            title = { Text("Xóa ghi chú?") },
            text = { Text("Chỉ ghi chú cá nhân này và dấu đánh dấu của nó sẽ bị xóa. Bản chép lời và nội dung cuộc họp vẫn được giữ nguyên.") },
            confirmButton = {
                TextButton(onClick = {
                    val exists = personalReviewNotes.any { it.id == note.id }
                    if (exists) { markSessionEdited(); deletedAnnotationIds = deletedAnnotationIds + note.id; personalReviewNotes = personalReviewNotes.filterNot { it.id == note.id } }
                    if (personalNotePreview == note) personalNotePreview = null
                    notePendingDeletion = null
                }) { Text("Xóa") }
            },
            dismissButton = { TextButton(onClick = { notePendingDeletion = null }) { Text("Hủy") } }
        )
    }

    if (showRenameMeetingDialog) {
        AlertDialog(
            onDismissRequest = { showRenameMeetingDialog = false },
            title = { Text("Đổi tên cuộc họp") },
            text = {
                OutlinedTextField(
                    value = renameMeetingDraft,
                    onValueChange = { renameMeetingDraft = it },
                    label = { Text("Tên cuộc họp") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    markSessionEdited()
                    val renamedTitle = renameMeetingDraft.trim()
                    meetingTitle = renamedTitle
                    showRenameMeetingDialog = false
                    val audio = selectedAudio
                    if (audio != null && workspaceLoadedFor == audio.uri.toString()) {
                        val workspace = MeetingWorkspace(
                            renamedTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations,
                            personalReviewNotes, transcriptHighlights, deletedAnnotationIds
                        )
                        val transcriptSnapshot = transcriptSegments.toList()
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    saveMeetingWorkspace(context, audio.uri.toString(), workspace)
                                    if (transcriptSnapshot.isNotEmpty()) {
                                        saveTranscriptDraft(context, audio, transcriptSnapshot)
                                    }
                                }
                                savedMeetingSessions = withContext(Dispatchers.IO) { listSavedMeetingSessions(context) }
                            } catch (error: Exception) {
                                transcriptError = "Đã đổi tên trên màn hình nhưng chưa lưu bền vững: ${error.localizedMessage ?: error.javaClass.simpleName}"
                            }
                        }
                    }
                }, enabled = renameMeetingDraft.trim().isNotEmpty()) {
                    Text("Lưu tên")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameMeetingDialog = false }) { Text("Hủy") }
            }
        )
    }

    if (showSavedMeetingsDialog) {
        AlertDialog(
            onDismissRequest = { showSavedMeetingsDialog = false },
            title = { Text("Các phiên họp đã lưu (${savedMeetingSessions.size})") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (savedMeetingSessions.isEmpty()) {
                        Text("Chưa có phiên nào được lưu. Sau khi chọn hoặc ghi âm và xử lý nội dung, phiên sẽ xuất hiện tại đây.")
                    }
                    savedMeetingSessions.forEach { session ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable {
                                val audio = AudioSelection(Uri.parse(session.audioUri), session.audioName, null)
                                selectedAudio = audio
                                showSavedMeetingsDialog = false
                            }) {
                                Text(session.title.ifBlank { session.audioName }, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${if (session.hasTranscript) "Có phụ đề" else "Chưa ASR"} · ${session.noteCount} ý chính · " +
                                        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(session.createdAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { sessionPendingDeletion = session }) {
                                Icon(Icons.Default.Delete, contentDescription = "Xóa cuộc họp")
                            }
                        }
                        Divider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSavedMeetingsDialog = false }) { Text("Đóng") } }
        )
    }

    sessionPendingDeletion?.let { session ->
        AlertDialog(
            onDismissRequest = { sessionPendingDeletion = null },
            title = { Text("Xóa cuộc họp?") },
            text = { Text("Xóa dữ liệu mnote cục bộ của “${session.title.ifBlank { session.audioName }}”? Bản ghi gốc do bạn chọn từ ứng dụng khác sẽ không bị xóa.") },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        // Capture the Vault session ID before local deletion removes sync metadata.
                        // AutoSync will publish this encrypted tombstone so every linked device hides the session.
                        DeletedSessionStore.markDeleted(context, session.audioUri)
                        deleteSavedMeetingSession(context, session.audioUri)
                        deletePublicSessionFiles(context, publicStorageTree, session.audioUri)
                    }
                        .onSuccess {
                            savedMeetingSessions = savedMeetingSessions.filterNot { it.audioUri == session.audioUri }
                            if (selectedAudio?.uri?.toString() == session.audioUri) selectedAudio = null
                            publicStorageStatus = "Đã xóa mnote cục bộ."
                        }
                        .onFailure { publicStorageStatus = "Không xóa được mnote: ${it.localizedMessage ?: "Lỗi lưu trữ."}" }
                    sessionPendingDeletion = null
                }) { Text("Xóa", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { sessionPendingDeletion = null }) { Text("Hủy") } }
        )
    }

    if (showVaultDialog) {
        VaultSetupDialog(onDismiss = { showVaultDialog = false })
    }

    if (showOneDriveDialog) {
        AlertDialog(
            onDismissRequest = { showOneDriveDialog = false },
            title = { Text("Kết nối OneDrive") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(oneDriveStatus)
                    Text("Đăng nhập chỉ cấp quyền cho MeetingNote truy cập tệp OneDrive theo quyền Files.ReadWrite. Toàn bộ phiên họp (audio, transcript, highlight, note và hashtag) được mã hóa ngay trên thiết bị; OneDrive chỉ nhận ciphertext và mã object ngẫu nhiên.", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = syncAutoEnabled, onCheckedChange = { enabled ->
                            syncAutoEnabled = enabled
                            context.getSharedPreferences("meetingnote_sync", android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean("auto_sync_enabled", enabled).apply()
                            syncTestStatus = if (enabled) "Đã bật tự đồng bộ; ban ngày kiểm tra lại sau 15 giây, ban đêm sau 90 giây kể từ khi lượt trước kết thúc."
                                else "Đã tắt tự đồng bộ. Dữ liệu cục bộ vẫn được lưu bình thường."
                        })
                        Column(Modifier.weight(1f)) {
                            Text("Tự động đồng bộ", fontWeight = FontWeight.SemiBold)
                            Text("Tự nhận cuộc họp mới từ OneDrive và tải lên phiên cục bộ có thay đổi khi Mnote ở nền trước. Ban ngày (06:00–21:59): chờ 15 giây; ban đêm (22:00–05:59): chờ 90 giây sau khi lượt trước kết thúc. Không chạy chồng lượt; xung đột được giữ nguyên.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    syncTestStatus?.let { status ->
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Nhật ký đồng bộ (${syncDiagnosticLog.size}/300)", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        clipboardManager.setText(AnnotatedString(syncDiagnosticLog.joinToString("\n\n")))
                                    }) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                                        Text("Sao chép tất cả")
                                    }
                                }
                                SelectionContainer {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        syncDiagnosticLog.forEach { entry ->
                                            Text(
                                                entry,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (entry.contains("Đã") || entry.contains("Thành công")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                softWrap = true
                                            )
                                            Divider()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            syncErrorDetails = null
                            syncTestStatus = "Đang bắt đầu đồng bộ toàn bộ Vault thủ công…"
                            onManualVaultSync(
                                { message -> syncTestStatus = message }
                            ) { result ->
                                syncTestStatus = result.fold(
                                    onSuccess = { syncErrorDetails = null; it },
                                    onFailure = {
                                        recordSyncFailure("Đồng bộ Vault thủ công", it)
                                        "Đồng bộ Vault chưa hoàn tất: ${it.localizedMessage ?: "Lỗi OneDrive."}"
                                    }
                                )
                                // Refresh the open editor as well as the meeting list: sync can
                                // persist a merged remote Workspace without changing selectedAudio.
                                remoteRefreshVersion++
                                scope.launch {
                                    savedMeetingSessions = withContext(Dispatchers.IO) {
                                        listSavedMeetingSessions(context)
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text("ĐỒNG BỘ TOÀN BỘ VAULT NGAY", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    OutlinedButton(
                        onClick = {
                            syncTestStatus = "Đang kiểm tra DNS hệ thống và HTTPS tới Microsoft Graph…"
                            onNetworkDiagnostic { result ->
                                syncTestStatus = result.fold(
                                    onSuccess = { it },
                                    onFailure = { "Kiểm tra mạng thất bại: " + (it.localizedMessage ?: "Lỗi không xác định.") }
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Chẩn đoán kết nối Microsoft Graph (chỉ đọc)") }
                    OutlinedButton(
                        onClick = {
                            vaultInventorySummary = null
                            syncTestStatus = "Đang quét Vault và nhập các phiên mới…"
                            onImportRemoteSessions { result ->
                                result.onSuccess { summary ->
                                    vaultInventorySummary = summary
                                    scope.launch {
                                        savedMeetingSessions = withContext(Dispatchers.IO) { listSavedMeetingSessions(context) }
                                    }
                                    syncTestStatus = "Đã quét Vault: nhập ${summary.imported} phiên mới; ${summary.alreadyPresent} phiên đã có; ${summary.conflicts} xung đột; ${summary.failed} lỗi."
                                }.onFailure { error ->
                                    syncTestStatus = "Chưa nhập được danh mục Vault: ${error.localizedMessage ?: "Lỗi đồng bộ."}"
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            "Chỉ nhập phiên mới\ntừ OneDrive",
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            softWrap = true,
                            maxLines = 2
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            vaultInventoryDiagnostics = null
                            vaultInventoryDiagnosticStatus = "Đang kiểm kê Vault chỉ đọc; không tải audio và không xóa dữ liệu…"
                            onInspectVaultInventory { result ->
                                result.onSuccess { report ->
                                    vaultInventoryDiagnostics = report
                                    vaultInventoryDiagnosticStatus = "Kiểm kê hoàn tất. Chỉ đọc; không thay đổi dữ liệu OneDrive."
                                    syncTestStatus = buildString {
                                        appendLine("KIỂM KÊ VAULT – CHỈ ĐỌC")
                                        appendLine("Tổng: ${report.totalObjects} object · ${formatFileSize(report.totalBytes)}")
                                        appendLine("Manifest: ${report.manifestObjects} · m_: ${report.typedManifestObjects}")
                                        appendLine("Chunk: ${report.typedChunkObjects} · tham chiếu: ${report.referencedChunkObjects} · chưa tham chiếu: ${report.unreferencedTypedChunkObjects}")
                                        appendLine("Dấu xóa: ${report.deletionMarkerObjects}")
                                        appendLine("Revision cũ: ${report.oldRevisionManifests} · head trùng: ${report.duplicateHeadManifests}")
                                        appendLine("Legacy chưa phân loại: ${report.legacyUnknownObjects} · ${formatFileSize(report.legacyUnknownBytes)}")
                                        appendLine("Metadata đã đọc: ${formatFileSize(report.metadataProbeBytes)} / ${formatFileSize(report.metadataProbeBudgetBytes)}")
                                        append("Không tải audio, không sửa hoặc xóa dữ liệu.")
                                    }
                                }.onFailure { error ->
                                    vaultInventoryDiagnosticStatus = "Kiểm kê chưa hoàn tất: ${error.localizedMessage ?: "Lỗi OneDrive."}"
                                    syncTestStatus = vaultInventoryDiagnosticStatus.orEmpty()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Kiểm kê dung lượng Vault (chỉ đọc)") }
                    vaultInventoryDiagnosticStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    vaultInventoryDiagnostics?.let { report ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("Báo cáo Vault", fontWeight = FontWeight.SemiBold)
                                Text("Tổng: ${report.totalObjects} object · ${formatFileSize(report.totalBytes)}")
                                Text("Manifest nhận diện: ${report.manifestObjects} · object m_: ${report.typedManifestObjects}")
                                Text("Chunk c_: ${report.typedChunkObjects} · được tham chiếu: ${report.referencedChunkObjects} · chưa được tham chiếu: ${report.unreferencedTypedChunkObjects}")
                                Text("Dấu xóa d_: ${report.deletionMarkerObjects}")
                                Text("Revision cũ: ${report.oldRevisionManifests} · manifest trùng ở revision cao nhất: ${report.duplicateHeadManifests}")
                                Text("Object legacy chưa phân loại: ${report.legacyUnknownObjects} · ${formatFileSize(report.legacyUnknownBytes)}")
                                Text("Tải metadata để nhận diện: ${formatFileSize(report.metadataProbeBytes)} / 16 MB tối đa")
                                Text("Không tải audio chunk. Không xóa hoặc sửa bất kỳ object nào.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { showVaultResetDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text("XÓA TOÀN BỘ NOTE + VAULT") }
                    vaultResetStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (showVaultResetDialog) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { showVaultResetDialog = false },
                            title = { Text("Xóa toàn bộ note và Vault?") },
                            text = {
                                Text("Thao tác không thể hoàn tác. Ứng dụng sẽ xóa toàn bộ object trong MeetingNoteVault trên OneDrive, bản ghi âm và ghi chú cục bộ, transcript, dữ liệu đồng bộ và thư mục Music/mnote đã xuất (nếu có quyền truy cập). Vault sẽ được để trống để bạn bắt đầu tạo note mới. Hãy thực hiện trên cả điện thoại và tablet; Auto Sync sẽ được tắt.")
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    showVaultResetDialog = false
                                    vaultResetStatus = "Đang xóa Vault và toàn bộ dữ liệu cuộc họp…"
                                    onResetAllData { result ->
                                        vaultResetStatus = result.fold(
                                            onSuccess = { it },
                                            onFailure = { "Reset chưa hoàn tất: ${it.localizedMessage ?: "Lỗi OneDrive."}" }
                                        )
                                        syncTestStatus = vaultResetStatus.orEmpty()
                                    }
                                }) { Text("XÓA TOÀN BỘ", color = MaterialTheme.colorScheme.error) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showVaultResetDialog = false }) { Text("Hủy") }
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            vaultLinkDiagnostics = null
                            vaultLinkDiagnosticStatus = "Đang đối chiếu liên kết cục bộ với Vault…"
                            onInspectVaultLinks { result ->
                                result.onSuccess { groups ->
                                    vaultLinkDiagnostics = groups
                                    vaultLinkDiagnosticStatus = "Đã kiểm tra ${groups.size} mã Vault. Chỉ đọc, không thay đổi dữ liệu."
                                    syncTestStatus = buildString {
                                        appendLine("ĐỐI CHIẾU LIÊN KẾT VAULT – CHỈ ĐỌC")
                                        appendLine("Đã kiểm tra ${groups.size} mã Vault.")
                                        groups.forEach { group ->
                                            appendLine()
                                            appendLine("Vault …${group.sessionIdHint} · revision ${group.remoteRevision}")
                                            group.localRecords.forEachIndexed { index, record ->
                                                appendLine("${index + 1}. ${record.title} · ${record.audioName}")
                                                appendLine("Ghi chú ${record.noteCount} · transcript ${if (record.hasTranscript) "có" else "không"}")
                                                appendLine("Local r${record.localRevision} · Vault r${record.remoteRevision}")
                                                appendLine(record.fingerprintStatus)
                                            }
                                        }
                                        append("Chỉ đọc; không sửa, gộp, xóa hoặc đồng bộ dữ liệu.")
                                    }
                                }.onFailure { error ->
                                    vaultLinkDiagnosticStatus = "Chưa kiểm tra được liên kết: ${error.localizedMessage ?: "Lỗi OneDrive."}"
                                    syncTestStatus = vaultLinkDiagnosticStatus.orEmpty()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Chi tiết liên kết Vault") }
                    OutlinedButton(
                        onClick = {
                            vaultConflictDiagnostics = null
                            vaultConflictDiagnosticStatus = "Đang đọc và kiểm tra các bản trùng revision cao nhất trên Vault…"
                            onInspectVaultConflicts { result ->
                                result.onSuccess { reports ->
                                    vaultConflictDiagnostics = reports
                                    vaultConflictDiagnosticStatus = if (reports.isEmpty()) {
                                        "Không tìm thấy phiên có nhiều manifest cùng revision cao nhất."
                                    } else {
                                        "Đã kiểm tra ${reports.size} nhóm xung đột. Chỉ đọc; không sửa hoặc xóa dữ liệu."
                                    }
                                    syncTestStatus = buildString {
                                        appendLine("KIỂM TRA XUNG ĐỘT VAULT – CHỈ ĐỌC")
                                        appendLine(vaultConflictDiagnosticStatus.orEmpty())
                                        reports.forEach { report ->
                                            appendLine()
                                            appendLine("Vault …${report.sessionIdHint} · revision ${report.revision}")
                                            appendLine(if (report.identicalPayload) "Payload các manifest giống nhau." else "Payload khác nhau hoặc chưa xác minh đủ.")
                                            report.manifests.forEachIndexed { index, manifest ->
                                                appendLine("${index + 1}. Object …${manifest.objectHint} · ${manifest.chunkCount} chunk · ${manifest.audioLength} byte · ${if (manifest.verified) "đã xác minh" else "chưa xác minh"}")
                                            }
                                        }
                                        append("Chỉ đọc; không sửa hoặc xóa dữ liệu.")
                                    }
                                }.onFailure { error ->
                                    vaultConflictDiagnosticStatus = "Không kiểm tra được: ${error.localizedMessage ?: "Lỗi OneDrive."}"
                                    syncTestStatus = vaultConflictDiagnosticStatus.orEmpty()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Đọc chi tiết xung đột Vault") }
                    vaultConflictDiagnosticStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    vaultConflictDiagnostics?.let { reports ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Báo cáo xung đột (chỉ đọc)", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Dấu vân tay được tính trên audio đã giải mã cùng workspace và transcript; nội dung cuộc họp không hiển thị hoặc gửi đi.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                reports.forEach { report ->
                                    Divider()
                                    Text("Mã Vault …${report.sessionIdHint} · revision ${report.revision}",
                                        fontWeight = FontWeight.SemiBold)
                                    Text(
                                        if (report.identicalPayload) "Kết quả: các bản có payload giống nhau."
                                        else "Kết quả: payload khác nhau hoặc có bản chưa xác minh được.",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    report.manifests.forEachIndexed { index, manifest ->
                                        Text(
                                            "${index + 1}. Object …${manifest.objectHint} · cập nhật ${manifest.updatedAt} · ${manifest.chunkCount} chunk · ${manifest.audioLength} byte",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Text(
                                            if (manifest.verified) "Đã đọc đủ audio · SHA-256 ${manifest.fingerprint}"
                                            else "Chưa xác minh được nội dung audio",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                    vaultLinkDiagnosticStatus?.let { status ->
                        Text(status, style = MaterialTheme.typography.bodySmall)
                    }
                    vaultLinkDiagnostics?.let { groups ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Đối chiếu từng mã Vault", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        val report = buildString {
                                            appendLine("BÁO CÁO ĐỐI CHIẾU VAULT")
                                            appendLine(vaultLinkDiagnosticStatus.orEmpty())
                                            appendLine("Chỉ đọc; không sửa, gộp, xóa hoặc đồng bộ dữ liệu.")
                                            groups.forEach { group ->
                                                appendLine()
                                                appendLine("Mã Vault …${group.sessionIdHint} · revision Vault ${group.remoteRevision}")
                                                group.localRecords.forEachIndexed { index, record ->
                                                    appendLine("${index + 1}. ${record.title}")
                                                    appendLine("Tệp: ${record.audioName}")
                                                    appendLine("Ghi chú: ${record.noteCount} · Transcript: ${if (record.hasTranscript) "Có" else "Chưa có"}")
                                                    appendLine("Revision cục bộ: ${record.localRevision} · Vault: ${record.remoteRevision}")
                                                    appendLine("Đối chiếu: ${record.fingerprintStatus}")
                                                }
                                            }
                                        }
                                        clipboardManager.setText(AnnotatedString(report))
                                    }) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                                        Text("Sao chép")
                                    }
                                }
                                Text(
                                    "Tên phiên và tên tệp dưới đây chỉ đọc từ thiết bị này. Không có thao tác sửa, gộp hoặc xóa.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (groups.isEmpty()) {
                                    Text("Không tìm thấy bản ghi cục bộ đang liên kết với các mã Vault.")
                                } else {
                                    groups.forEach { group ->
                                        Divider()
                                        Text(
                                            "Mã Vault …${group.sessionIdHint} · ${group.localRecords.size} bản ghi cục bộ · revision Vault ${group.remoteRevision}",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        group.localRecords.forEachIndexed { index, record ->
                                            Column(
                                                Modifier.fillMaxWidth().padding(start = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text("${index + 1}. ${record.title}", fontWeight = FontWeight.Medium)
                                                Text("Tệp: ${record.audioName}", style = MaterialTheme.typography.bodySmall)
                                                Text(
                                                    "Ghi chú: ${record.noteCount} · Bản chép lời: ${if (record.hasTranscript) "Có" else "Chưa có"}",
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                                Text(
                                                    "Revision cục bộ: ${record.localRevision} · Revision Vault mới nhất: ${record.remoteRevision}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    "Đối chiếu nội dung: ${record.fingerprintStatus}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (record.fingerprintStatus.startsWith("Payload khác")) MaterialTheme.colorScheme.error
                                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    vaultInventorySummary?.let { summary ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Kiểm kê Vault", fontWeight = FontWeight.SemiBold)
                                Text("Tổng phiên đang có trên thiết bị: ${summary.localTotal}")
                                Text("Bản ghi cục bộ có liên kết Vault: ${summary.localLinkedRecords}")
                                Text("Số phiên Vault duy nhất đã liên kết: ${summary.localLinked}")
                                Text("Bản ghi liên kết trùng: ${summary.localDuplicateLinks}")
                                Text("Số phiên liên kết được tính theo mã Vault duy nhất; bản ghi trùng được thống kê riêng.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Chỉ lưu cục bộ, chưa liên kết: ${summary.localUnlinked}")
                                Text("Đã liên kết nhưng không thấy trên Vault: ${summary.localMissingRemote}")
                                Text("Tổng phiên trên OneDrive: ${summary.remoteSessions}")
                                Text("Phiên trên Vault chưa có ở thiết bị: ${summary.remoteOnly}")
                                Text("Đã nhập lần này: ${summary.imported} · Xung đột: ${summary.conflicts} · Lỗi: ${summary.failed}")
                                Text("Kiểm kê chỉ đọc; không xóa hoặc ghi đè phiên nào. Phiên cục bộ chưa liên kết chưa thể đối chiếu với thiết bị kia.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = onConnectOneDrive) { Text("Đăng nhập / kiểm tra OneDrive") }
            },
            dismissButton = { TextButton(onClick = { showOneDriveDialog = false }) { Text("Đóng") } }
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Riêng tư là mặc định") },
            text = { Text("Toàn bộ bản ghi âm, bản chép lời và ghi chú được lưu trên điện thoại. Nhận dạng và xử lý âm thanh diễn ra ngay trên thiết bị. MeetingNote không tải nội dung cuộc họp lên cloud và không gửi nội dung tới máy chủ bên ngoài.") },
            confirmButton = { TextButton(onClick = { showPrivacyDialog = false }) { Text("Đã hiểu") } }
        )
    }

    if (showReviewDialog) {
        AlertDialog(
            onDismissRequest = { showReviewDialog = false },
            title = { Text("Ghi chú cá nhân") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Đoạn được ghi chú:", style = MaterialTheme.typography.labelSmall)
                    Text("“${selectedTranscriptText.take(220)}”", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = reviewNoteDraft, onValueChange = { reviewNoteDraft = it }, label = { Text("Gõ ghi chú tự do…") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (selectedTranscriptText.isNotBlank() && reviewNoteDraft.isNotBlank()) {
                        val existing = editingReviewNoteId?.let { id -> personalReviewNotes.firstOrNull { it.id == id } }
                        val resolvedExisting = existing?.let { resolvePersonalNoteAnchors(transcriptText, listOf(it)).firstOrNull()?.second }
                        val selection = transcriptFieldValue.selection
                        val start = existing?.anchorStart?.takeIf { it >= 0 }
                            ?: resolvedExisting?.minus(existing?.quote?.length ?: 0)
                            ?: selection.min.coerceIn(0, transcriptText.length)
                        val end = existing?.anchorEnd?.takeIf { it > start }
                            ?: resolvedExisting?.coerceAtLeast(start)
                            ?: selection.max.coerceIn(start, transcriptText.length)
                        val contextStart = (start - 48).coerceAtLeast(0)
                        val contextEnd = (end + 48).coerceAtMost(transcriptText.length)
                        val anchorContext = transcriptText.substring(contextStart, contextEnd)
                        val updated = PersonalReviewNote(
                            selectedTranscriptText.trim(), "Ghi chú", reviewNoteDraft.trim(),
                            start, end, anchorContext, newNoteItemId()
                        )
                        markSessionEdited()
                        if (existing != null) deletedAnnotationIds = deletedAnnotationIds + existing.id
                        personalReviewNotes = personalReviewNotes.filterNot { existing != null && it.id == existing.id } + updated
                        editingReviewNoteId = null
                        reviewNoteDraft = ""; selectedTranscriptText = ""
                    }
                    showReviewDialog = false
                }) { Text("Lưu") }
            },
            dismissButton = { TextButton(onClick = { showReviewDialog = false }) { Text("Hủy") } }
        )
    }
    if (showSavedNotesDialog) {
        AlertDialog(
            onDismissRequest = { showSavedNotesDialog = false },
            title = { Text("Ghi chú cá nhân (${personalReviewNotes.size})") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    personalReviewNotes.forEachIndexed { index, item ->
                        Column {
                            Text(item.type, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            Text("“${item.quote}”", style = MaterialTheme.typography.bodySmall)
                            Text(item.note, style = MaterialTheme.typography.bodyMedium)
                            Row {
                                TextButton(onClick = {
                                    selectedTranscriptText = item.quote
                                    reviewNoteDraft = item.note
                                    editingReviewNoteId = item.id
                                    showSavedNotesDialog = false
                                    showReviewDialog = true
                                }) { Text("Sửa") }
                                TextButton(onClick = { notePendingDeletion = item }) { Text("Xóa") }
                            }
                        }
                        Divider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSavedNotesDialog = false }) { Text("Đóng") } }
        )
    }

}
}

@Composable
private fun VaultSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { LocalVaultStore(context.applicationContext) }
    var recoveryKey by remember { mutableStateOf<String?>(null) }
    var acknowledged by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var createdHere by remember { mutableStateOf(false) }
    var alreadyConfigured by remember { mutableStateOf(store.hasVault()) }
    val exportEnvelope = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val bytes = store.readRecoveryEnvelope()
                try {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("Không mở được tệp đích.")
                } finally {
                    bytes.fill(0)
                }
            }.onSuccess { statusMessage = "Đã xuất tệp khôi phục đã mã hóa. Tệp này không chứa Recovery Key." }
                .onFailure { statusMessage = it.localizedMessage ?: "Không xuất được tệp khôi phục." }
        }
    }
    val importEnvelope = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val recovery = recoveryKey?.trim().orEmpty()
                require(recovery.isNotBlank()) { "Nhập Recovery Key trước khi chọn tệp." }
                val envelope = context.contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(70)
                    var total = 0
                    while (total < buffer.size) {
                        val count = input.read(buffer, total, buffer.size - total)
                        if (count < 0) break
                        total += count
                    }
                    require(total == 69 && input.read() == -1) {
                        "Tệp recovery envelope không đúng kích thước."
                    }
                    buffer.copyOf(total)
                } ?: error("Không đọc được tệp khôi phục.")
                try {
                    store.restoreWithRecoveryKey(envelope, recovery)
                } finally {
                    envelope.fill(0)
                }
            }.onSuccess {
                alreadyConfigured = true
                recoveryKey = null
                statusMessage = "Khôi phục vault trên thiết bị này thành công."
            }.onFailure { statusMessage = it.localizedMessage ?: "Không khôi phục được vault." }
        }
    }

    AlertDialog(
        onDismissRequest = { if (recoveryKey == null) onDismiss() },
        title = { Text("Kho mã hóa MeetingNote") },
        text = {
            Column(
                Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Kho mã hóa bảo vệ khóa dữ liệu trên thiết bị. Recovery Key dùng để khôi phục vault trên điện thoại hoặc máy tính bảng khác.")
                if (alreadyConfigured) {
                    Text("Thiết bị này đã có vault cục bộ.")
                    OutlinedButton(onClick = { exportEnvelope.launch("MeetingNote-recovery-envelope.mne") }) {
                        Text("Xuất tệp khôi phục đã mã hóa")
                    }
                    Text("Chỉ tệp envelope được xuất; tệp không chứa Recovery Key. Hãy giữ Recovery Key riêng.")
                } else if (createdHere) {
                    Text("RECOVERY KEY — hãy lưu chính xác ở nơi an toàn. MeetingNote không thể xem lại khóa này sau khi đóng.")
                    SelectionContainer {
                        Text(recoveryKey.orEmpty(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { exportEnvelope.launch("MeetingNote-recovery-envelope.mne") }) {
                        Text("Xuất tệp khôi phục đã mã hóa")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it })
                        Text("Tôi đã lưu Recovery Key ở nơi an toàn.")
                    }
                    Text("Không lưu Recovery Key cùng thư mục OneDrive đồng bộ.")
                } else {
                    Text("Khôi phục trên thiết bị mới: nhập Recovery Key, sau đó chọn tệp recovery envelope đã xuất từ thiết bị cũ.")
                    OutlinedTextField(
                        value = recoveryKey.orEmpty(),
                        onValueChange = { recoveryKey = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Recovery Key") },
                        singleLine = true
                    )
                    OutlinedButton(
                        onClick = { importEnvelope.launch(arrayOf("application/octet-stream", "*/*")) },
                        enabled = !recoveryKey.isNullOrBlank()
                    ) { Text("Chọn tệp và khôi phục vault") }
                    if (recoveryKey == null) {
                        Text("Hoặc tạo vault mới trên thiết bị này.")
                        Button(onClick = {
                            runCatching { store.createVault() }
                                .onSuccess { recoveryKey = it.recoveryKey; createdHere = true; statusMessage = null }
                                .onFailure { statusMessage = it.localizedMessage ?: "Không tạo được vault." }
                        }) { Text("Tạo Recovery Key mới") }
                    }
                }
                statusMessage?.let { Text(it, color = if (it.startsWith("Đã") || it.startsWith("Khôi phục")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            when {
                alreadyConfigured -> TextButton(onClick = onDismiss) { Text("Đóng") }
                recoveryKey == null -> TextButton(onClick = onDismiss) { Text("Để sau") }
                else -> Button(onClick = onDismiss, enabled = acknowledged) { Text("Hoàn tất") }
            }
        },
        dismissButton = {
            if (recoveryKey != null && !alreadyConfigured && !createdHere) {
                TextButton(onClick = { if (acknowledged) onDismiss() }) { Text("Đóng") }
            }
        }
    )
}

private fun resolveAudioExcerptRanges(
    notes: String,
    transcript: String,
    highlights: List<TranscriptHighlight>,
    segments: List<TranscriptSegment>
): List<AudioExcerptRange> {
    if (notes.isBlank() || transcript.isBlank() || highlights.isEmpty() || segments.isEmpty()) return emptyList()
    data class TimedText(val start: Int, val end: Int, val startMs: Long, val endMs: Long)
    var cursor = 0
    val timedSegments = segments.mapNotNull { segment ->
        val value = segment.text.trim()
        if (value.isEmpty()) return@mapNotNull null
        val start = cursor
        val end = start + value.length
        cursor = end + 1
        TimedText(start, end, segment.startMs, segment.endMs)
    }
    val selected = notes.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.flatMap { note ->
        highlights.asSequence().filter { range ->
            range.start >= 0 && range.end <= transcript.length && transcript.substring(range.start, range.end).trim() == note
        }
    }.mapNotNull { highlight ->
        val touched = timedSegments.filter { it.end > highlight.start && it.start < highlight.end }
        if (touched.isEmpty()) null else AudioExcerptRange(
            (touched.first().startMs - 300L).coerceAtLeast(0L),
            touched.last().endMs + 300L
        )
    }.sortedBy { it.startMs }.toList()
    if (selected.isEmpty()) return emptyList()
    val merged = mutableListOf<AudioExcerptRange>()
    selected.forEach { item ->
        val last = merged.lastOrNull()
        if (last != null && item.startMs <= last.endMs + 150L) {
            merged[merged.lastIndex] = AudioExcerptRange(last.startMs, maxOf(last.endMs, item.endMs))
        } else merged += item
    }
    return merged
}

private fun buildTranscriptAnnotatedString(text: String, highlights: List<TranscriptHighlight>): AnnotatedString = buildAnnotatedString {
    append(text)
    highlights.forEach { item ->
        val start = item.start.coerceIn(0, text.length)
        val end = item.end.coerceIn(start, text.length)
        if (end > start) {
            if (item.colorHex == "__STRIKE__") {
                addStyle(SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough), start, end)
            } else {
                runCatching { addStyle(SpanStyle(background = Color(android.graphics.Color.parseColor(item.colorHex))), start, end) }
            }
        }
    }}

private fun formatTranscriptSegments(segments: List<TranscriptSegment>): String =
    segments.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

private fun speakerDisplayLabel(speakerId: String?, speakerIds: List<String>): String {
    if (speakerId == null) return "Chưa xác định"
    val index = speakerIds.indexOf(speakerId)
    return if (index >= 0) "Người nói ${index + 1}" else "Người nói"
}

private fun formatSpeakerLabeledTranscript(
    segments: List<TranscriptSegment>,
    speakerIds: List<String>
): String = groupConsecutiveSpeakerSegments(segments).joinToString("\n\n") { run ->
    val label = speakerDisplayLabel(run.speakerId, speakerIds) + ":"
    val text = segments.subList(run.startIndex, run.endExclusive).joinToString(" ") { it.text.trim() }
    "$label\n$text"
}

/**
 * Adds note markers only to the rendered transcript. The underlying TextFieldValue,
 * saved ASR segments, search text and exports remain free of marker glyphs.
 */
private class TranscriptNoteMarkerTransformation(
    private val notes: List<PersonalReviewNote>,
    private val markerTransparent: Boolean = false
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {        val positions = resolvePersonalNoteAnchors(text.text, notes).map { it.second }.distinct().sorted()
        if (positions.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val marker = " ▲"
        val transformed = buildAnnotatedString {
            var cursor = 0
            positions.forEach { position ->
                val safe = position.coerceIn(cursor, text.length)
                append(text.subSequence(cursor, safe))
                withStyle(SpanStyle(color = if (markerTransparent) Color.Transparent else Color(0xFFE0A52B), fontWeight = FontWeight.Bold)) { append(marker) }
                cursor = safe
            }
            append(text.subSequence(cursor, text.length))
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                val safe = offset.coerceIn(0, text.length)
                return safe + positions.count { it <= safe } * marker.length
            }
            override fun transformedToOriginal(offset: Int): Int {
                val safe = offset.coerceIn(0, transformed.length)
                var removed = 0
                for (position in positions) {
                    val markerStart = position + removed
                    if (safe < markerStart) break
                    if (safe <= markerStart + marker.length) return position
                    removed += marker.length
                }
                return (safe - removed).coerceIn(0, text.length)
            }
        }
        return TransformedText(transformed, mapping)
    }
}

private fun resolvePersonalNoteAnchors(
    transcript: String,
    notes: List<PersonalReviewNote>
): List<Pair<PersonalReviewNote, Int>> = notes.mapNotNull { note ->
    val start = if (note.anchorStart >= 0 && note.anchorEnd > note.anchorStart &&
        note.anchorEnd <= transcript.length &&
        transcript.substring(note.anchorStart, note.anchorEnd).trim() == note.quote.trim()
    ) note.anchorStart else {
        val contextAt = note.anchorContext.takeIf { it.isNotBlank() }?.let { transcript.indexOf(it) } ?: -1
        val quoteInContext = note.anchorContext.indexOf(note.quote)
        if (contextAt >= 0 && quoteInContext >= 0) contextAt + quoteInContext
        else transcript.indexOf(note.quote).takeIf { it >= 0 }
    }
    val end = if (start == note.anchorStart && note.anchorEnd > start) note.anchorEnd
        else start?.plus(note.quote.length)
    end?.takeIf { it in 1..transcript.length }?.let { note to it }
}

private fun findPersonalNoteAtPosition(
    transcript: String,
    notes: List<PersonalReviewNote>,
    layout: TextLayoutResult,
    touchX: Float,
    touchY: Float,
    touchRadiusPx: Float
): PersonalReviewNote? {
    val anchors = resolvePersonalNoteAnchors(transcript, notes).sortedBy { it.second }
    var insertedCharacters = 0
    for ((note, anchorEnd) in anchors) {
        // The transformation inserts " ▲" after each anchor. Hit-test the
        // actual triangle glyph's layout box, not the caret offset returned
        // by getOffsetForPosition (which is ambiguous at line and viewport edges).
        val triangleOffset = anchorEnd + insertedCharacters + 1
        if (triangleOffset in 0 until layout.layoutInput.text.length) {
            val glyph = layout.getBoundingBox(triangleOffset)
            if (touchX >= glyph.left - touchRadiusPx &&
                touchX <= glyph.right + touchRadiusPx &&
                touchY >= glyph.top - touchRadiusPx &&
                touchY <= glyph.bottom + touchRadiusPx
            ) return note
        }
        insertedCharacters += 2
    }
    return null
}

private fun transcriptDraftFile(context: android.content.Context, audio: AudioSelection): File {
    val key = MessageDigest.getInstance("SHA-256")
        .digest(audio.uri.toString().toByteArray(Charsets.UTF_8))
        .take(12)
        .joinToString("") { "%02x".format(it) }
    return File(File(context.filesDir, "transcripts").apply { mkdirs() }, "draft_" + key + ".json")
}

private fun saveTranscriptDraft(context: android.content.Context, audio: AudioSelection, segments: List<TranscriptSegment>) {
    val file = transcriptDraftFile(context, audio)
    val existingCreatedAt = runCatching {
        if (file.isFile) JSONObject(readAtomicText(file)).optLong("createdAt", 0L) else 0L
    }.getOrDefault(0L)
    val createdAt = existingCreatedAt.takeIf { it > 0L }
        ?: meetingCreatedAt(audio.name, audio.uri.toString()).takeIf { it > 0L }
        ?: System.currentTimeMillis()
    val root = JSONObject()
        .put("audioUri", audio.uri.toString())
        .put("audioName", audio.name)
        .put("createdAt", createdAt)
        .put("originalText", formatTranscriptSegments(segments))
        .put("segments", JSONArray().apply {
            segments.forEach { segment ->
                put(JSONObject()
                    .put("startMs", segment.startMs)
                    .put("endMs", segment.endMs)
                    .put("text", segment.text)
                    .put("speakerId", segment.speakerId)
                    .put("rawText", segment.rawText)
                    .put("speakerEmbedding", segment.speakerEmbedding?.let { vector -> JSONArray().apply { vector.forEach { put(it.toDouble()) } } }))
            }
        })
    val serialized = root.toString()
    if (!file.isFile || runCatching { readAtomicText(file) }.getOrNull() != serialized) {
        writeAtomicText(file, serialized)
        ActivityLog.record(
            context, "TRANSCRIPT", "draft_saved",
            details = mapOf(
                "segmentCount" to segments.size,
                "textChars" to formatTranscriptSegments(segments).length,
                "bytes" to file.length()
            )
        )
    }
}

private fun loadTranscriptDraft(context: android.content.Context, audio: AudioSelection): List<TranscriptSegment>? {
    val file = transcriptDraftFile(context, audio)
    if (!file.isFile) {
        ActivityLog.record(
            context, "TRANSCRIPT", "draft_missing", "WARN",
            details = mapOf("uriScheme" to audio.uri.scheme)
        )
        return null
    }
    return try {
        val root = JSONObject(readAtomicText(file))
        if (root.optString("audioUri") != audio.uri.toString()) {
            ActivityLog.record(context, "TRANSCRIPT", "draft_uri_mismatch", "WARN")
            return null
        }
        val items = root.optJSONArray("segments")
        if (items == null) {
            ActivityLog.record(context, "TRANSCRIPT", "draft_segments_missing", "WARN")
            return null
        }
        val segments = buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                add(TranscriptSegment(
                    startMs = item.optLong("startMs"),
                    endMs = item.optLong("endMs"),
                    text = item.optString("text"),
                    speakerId = item.optString("speakerId").takeIf { it.isNotBlank() },
                    rawText = item.optString("rawText").takeIf { it.isNotBlank() },
                    speakerEmbedding = item.optJSONArray("speakerEmbedding")?.let { vector ->
                        buildList { for (vectorIndex in 0 until vector.length()) add(vector.optDouble(vectorIndex).toFloat()) }
                    }
                ))
            }
        }
        ActivityLog.record(
            context, "TRANSCRIPT", "draft_loaded",
            if (segments.isEmpty()) "WARN" else "OK",
            details = mapOf(
                "segmentCount" to segments.size,
                "textChars" to formatTranscriptSegments(segments).length,
                "bytes" to file.length()
            )
        )
        segments
    } catch (error: Exception) {
        ActivityLog.record(context, "TRANSCRIPT", "draft_load_failed", "ERROR", error = error)
        null
    }
}

private fun formatFileSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1) "%.1f MB".format(mb) else "%.0f KB".format(bytes / 1024.0)
}

private fun formatTimestamp(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

private fun formatDuration(milliseconds: Long): String {
    return if (milliseconds >= 60_000L) {
        "%.1f phút".format(milliseconds / 60_000.0)
    } else {
        "%.1f giây".format(milliseconds / 1000.0)
    }
}

/** Expands a drag selection to complete Unicode words, including Vietnamese combining marks. */
internal fun snapTranscriptSelectionToWords(text: String, rawStart: Int, rawEnd: Int): IntRange? {
    if (text.isEmpty()) return null
    var start = rawStart.coerceIn(0, text.length)
    var end = rawEnd.coerceIn(0, text.length)
    if (end < start) { val swap = start; start = end; end = swap }
    if (end == start) return null
    if (start > 0 && start < text.length && Character.isLowSurrogate(text[start]) && Character.isHighSurrogate(text[start - 1])) start--
    if (end > 0 && end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end++
    fun isWordCodePoint(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return Character.isLetterOrDigit(codePoint) ||
            type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }
    while (start > 0) {
        val cp = text.codePointBefore(start)
        if (!isWordCodePoint(cp)) break
        start -= Character.charCount(cp)
    }
    while (end < text.length) {
        val cp = text.codePointAt(end)
        if (!isWordCodePoint(cp)) break
        end += Character.charCount(cp)
    }
    return if (end > start) start until end else null
}

/** Merges overlapping or directly adjacent ranges of the same markup kind/color only. */
internal fun rangesTouchAcrossWhitespace(
    firstStart: Int, firstEnd: Int, secondStart: Int, secondEnd: Int, text: String
): Boolean {
    if (firstStart <= secondEnd && firstEnd >= secondStart) return true
    val leftEnd = minOf(firstEnd, secondEnd)
    val rightStart = maxOf(firstStart, secondStart)
    if (leftEnd > rightStart || leftEnd < 0 || rightStart > text.length) return false
    return text.substring(leftEnd, rightStart).all { it.isWhitespace() }
}

/** Merges same-color ranges even when separated only by transcript whitespace/newlines. */
internal fun mergeAdjacentMarkupRanges(
    existing: List<TranscriptHighlight>,
    incoming: TranscriptHighlight,
    transcriptText: String = ""
): List<TranscriptHighlight> {
    var start = incoming.start
    var end = incoming.end
    val mergeable = existing.filter { it.colorHex == incoming.colorHex }
    var changed: Boolean
    do {
        changed = false
        mergeable.forEach { item ->
            if (rangesTouchAcrossWhitespace(item.start, item.end, start, end, transcriptText) &&
                (item.start < start || item.end > end)) {
                start = minOf(start, item.start)
                end = maxOf(end, item.end)
                changed = true
            }
        }
    } while (changed)
    val retained = existing.filterNot {
        it.colorHex == incoming.colorHex && rangesTouchAcrossWhitespace(it.start, it.end, start, end, transcriptText)
    }
    // A merged range is a new logical object. The caller records every consumed
    // range ID in the deletion ledger so a stale remote copy cannot win by ID.
    return (retained + TranscriptHighlight(start, end, incoming.colorHex, incoming.id))
        .sortedWith(compareBy<TranscriptHighlight> { it.start }.thenBy { it.end })
}

/** Removes markup beneath a new stroke, preserving any non-covered left/right fragments. */
internal fun eraseMarkupRange(
    existing: List<TranscriptHighlight>, eraseStart: Int, eraseEnd: Int
): List<TranscriptHighlight> = existing.flatMap { item ->
    if (item.end <= eraseStart || item.start >= eraseEnd) listOf(item)
    else buildList {
        val keepLeft = item.start < eraseStart
        val keepRight = item.end > eraseEnd
        // Any changed range gets a fresh identity. The old ID is tombstoned by
        // MainActivity, preventing a concurrent unedited remote range from returning.
        if (keepLeft) add(item.copy(end = eraseStart, id = newNoteItemId()))
        if (keepRight) add(item.copy(start = eraseEnd, id = newNoteItemId()))
    }
}.filter { it.end > it.start }.sortedBy { it.start }
