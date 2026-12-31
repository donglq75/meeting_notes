package com.donglq.meetingnote

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.donglq.meetingnote.sync.VaultOperationCoordinator
import com.donglq.meetingnote.sync.VaultSessionSync
import com.donglq.meetingnote.sync.auth.OneDriveAuthManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates the full-catalog AutoSync pass independently of the Activity UI.
 * All storage and sync semantics remain delegated to the existing stores/coordinator.
 */
internal class VaultAutoSyncCoordinator(
    context: Context,
    private val authManager: OneDriveAuthManager,
    private val shouldContinueAutoSync: () -> Boolean,
    private val runOnMain: (() -> Unit) -> Unit
) {
    private val app = context.applicationContext

fun run(
        onProgress: (String) -> Unit,
        onComplete: (Result<String>) -> Unit,
        forceManual: Boolean = false
    ) {
        // Manual runs bypass the Auto Sync preference but share its in-process gate.
        // Automatic sync must stop when the Activity leaves the foreground.
        // Explicit manual runs remain available even if lifecycle state changes.
        val shouldContinueSync = { forceManual || shouldContinueAutoSync() }
        val syncOperationId = ActivityLog.newOperationId()
        if (!shouldContinueSync()) {
            ActivityLog.record(app, "SYNC", "skipped", "WARN", syncOperationId,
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
            authManager.acquireTokenSilently { tokenResult ->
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
                    runOnMain { onProgress("Đã lấy token. Đang đọc danh mục và tìm phiên mới trên OneDrive…") }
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
                                val transcript = TranscriptDraftStore.load(applicationContext, audio).orEmpty()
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
}
