package com.donglq.meetingnote

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import com.donglq.meetingnote.sync.VaultOperationCoordinator
import com.donglq.meetingnote.sync.VaultSessionSync
import com.donglq.meetingnote.sync.auth.OneDriveAuthManager
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Coordinates Activity-facing Vault operations and their UI callbacks.
 *
 * Vault encryption, manifests, conflict resolution, and persistence remain in
 * VaultSessionSync; this class only owns the Activity orchestration layer.
 */
internal class VaultActivityController(
    private val activity: ComponentActivity,
    private val oneDriveAuthManager: OneDriveAuthManager,
    private val activityForeground: AtomicBoolean,
    private val onStatus: (String) -> Unit
) {
    /**
     * Full-catalog AutoSync pass. First import every remote-only session, then
     * publish every local session. VaultSessionSync keeps unchanged sessions as
     * no-ops and refuses to overwrite a newer remote revision.
     */
    private fun isAutoSyncEnabledNow(): Boolean =
        activity.applicationContext.getSharedPreferences("meetingnote_sync", android.content.Context.MODE_PRIVATE)
            .getBoolean("auto_sync_enabled", false)

    private fun shouldContinueAutoSyncNow(): Boolean =
        com.donglq.meetingnote.sync.shouldRunAutoSync(
            enabled = isAutoSyncEnabledNow(),
            foreground = activityForeground.get()
        )

    fun autoSyncAllSessions(
        onProgress: (String) -> Unit,
        onComplete: (Result<String>) -> Unit,
        forceManual: Boolean = false
    ) {
        VaultAutoSyncCoordinator(
            activity.applicationContext,
            oneDriveAuthManager,
            ::shouldContinueAutoSyncNow
        ) { action ->
            activity.runOnUiThread(action)
        }.run(onProgress, onComplete, forceManual)
    }


    fun resetAllMeetingData(onComplete: (Result<String>) -> Unit) {
        oneDriveAuthManager.acquireTokenSilently { tokenResult ->
            tokenResult.onSuccess { token ->
                CoroutineScope(Dispatchers.IO).launch {
                    val result = runCatching {
                        val report = VaultSessionSync(activity.applicationContext, { oneDriveAuthManager.acquireTokenSilently() }) { message ->
                            activity.runOnUiThread { onStatus(message) }
                        }.resetAllMeetingData()
                        "Đã reset xong: xóa ${report.remoteObjectsDeleted} object OneDrive, ${report.localFilesDeleted} nhóm tệp cục bộ. " +
                            if (report.exportedNotesDirectoryDeleted) "Đã xóa cả bản xuất Music/mnote." else "Không tìm thấy hoặc không có quyền thư mục Music/mnote; bản xuất ngoài app (nếu có) vẫn còn."
                    }
                    activity.runOnUiThread {
                        onComplete(result)
                        if (result.isSuccess) activity.recreate()
                    }
                }
            }.onFailure { error -> activity.runOnUiThread { onComplete(Result.failure(error)) } }
        }
    }

    fun inspectVaultInventory(onComplete: (Result<com.donglq.meetingnote.sync.VaultInventoryReport>) -> Unit) {
        oneDriveAuthManager.acquireTokenSilently { tokenResult ->
            tokenResult.onSuccess { token ->
                CoroutineScope(Dispatchers.IO).launch {
                    val result = runCatching {
                        VaultSessionSync(activity.applicationContext, { oneDriveAuthManager.acquireTokenSilently() }) { message ->
                            activity.runOnUiThread { onStatus(message) }
                        }.inspectVaultInventory()
                    }
                    activity.runOnUiThread { onComplete(result) }
                }
            }.onFailure { error -> activity.runOnUiThread { onComplete(Result.failure(error)) } }
        }
    }

    fun inspectVaultLinks(onComplete: (Result<List<com.donglq.meetingnote.sync.VaultLinkGroup>>) -> Unit) {
        oneDriveAuthManager.acquireTokenSilently { tokenResult ->
            tokenResult.onSuccess { token ->
                CoroutineScope(Dispatchers.IO).launch {
                    val result = runCatching {
                        VaultSessionSync(activity.applicationContext, { oneDriveAuthManager.acquireTokenSilently() }).inspectVaultLinks()
                    }
                    activity.runOnUiThread { onComplete(result) }
                }
            }.onFailure { error -> activity.runOnUiThread { onComplete(Result.failure(error)) } }
        }
    }

    fun inspectVaultConflicts(onComplete: (Result<List<com.donglq.meetingnote.sync.VaultConflictReport>>) -> Unit) {
        oneDriveAuthManager.acquireTokenSilently { tokenResult ->
            tokenResult.onSuccess { token ->
                CoroutineScope(Dispatchers.IO).launch {
                    val result = runCatching {
                        VaultSessionSync(activity.applicationContext, { oneDriveAuthManager.acquireTokenSilently() }).inspectVaultConflicts()
                    }
                    activity.runOnUiThread { onComplete(result) }
                }
            }.onFailure { error -> activity.runOnUiThread { onComplete(Result.failure(error)) } }
        }
    }

    /** Read-only connectivity probe: system DNS + unauthenticated HTTPS to Microsoft Graph. No meeting data or tokens. */
    fun runNetworkDiagnostic(onComplete: (Result<String>) -> Unit) {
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
            activity.runOnUiThread { onComplete(report) }
        }
    }

    fun checkAndRestoreRemoteUpdate(uri: Uri, onComplete: (Result<AudioSelection?>) -> Unit) {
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
                                activity.applicationContext, { token },
                                shouldContinueAutoSync = ::shouldContinueAutoSyncNow
                            )
                            if (!sync.hasRemoteUpdate(uri.toString())) null
                            else {
                                val restored = sync.restore(uri.toString())
                                AudioSelection(restored.audioUri, restored.audioName, restored.audioSize)
                            }
                        }
                        activity.runOnUiThread {
                            try {
                                onComplete(result)
                            } finally {
                                VaultOperationCoordinator.releaseActivityGate()
                            }
                        }
                    }
                }.onFailure { error ->
                    activity.runOnUiThread {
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
                activity.runOnUiThread { onComplete(Result.failure(error)) }
            }
        }
    }

    fun importRemoteSessions(onComplete: (Result<com.donglq.meetingnote.sync.VaultImportSummary>) -> Unit) {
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
                                activity.applicationContext,
                                { oneDriveAuthManager.acquireTokenSilently() }
                            ).importMissingRemoteSessions()
                        }
                        activity.runOnUiThread {
                            try {
                                onComplete(result)
                            } finally {
                                VaultOperationCoordinator.releaseActivityGate()
                            }
                        }
                    }
                }.onFailure { error ->
                    activity.runOnUiThread {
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
                activity.runOnUiThread { onComplete(Result.failure(error)) }
            }
        }
    }

}
