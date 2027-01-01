package com.donglq.meetingnote.sync.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException

/**
 * Microsoft Graph transport for already-encrypted MeetingNote objects.
 *
 * The provider accepts only opaque IDs and ciphertext. It never receives Vault keys
 * or plaintext meeting data. Files larger than the simple-upload limit are rejected
 * until the resumable upload-session implementation is enabled.
 */
class OneDriveGraphStorageProvider(
    private val accessToken: suspend () -> String,
    private val http: GraphHttpClient = RetryingGraphHttpClient(UrlConnectionGraphHttpClient()),
    private val folderName: String = DEFAULT_FOLDER,
    private val onDiagnostic: (String) -> Unit = {},
    private val allowRequest: suspend () -> Boolean = { true }
) : CloudStorageProvider {

    override val providerId: String = "onedrive-business"

    @Volatile private var cachedFolderId: String? = null
    @Volatile private var cachedDriveId: String? = null
    private val requestCount = AtomicLong(0)
    private val downloadedBytes = AtomicLong(0)
    private val uploadedBytes = AtomicLong(0)

    override suspend fun listObjects(continuationToken: String?): ObjectPage = withContext(Dispatchers.IO) {
        val folderId = ensureFolder()
        val url = continuationToken?.also(::requireGraphUrl)
            ?: "$GRAPH_ROOT/me/drive/items/$folderId/children?\$select=id,name,size,lastModifiedDateTime,eTag,file&\$top=200"
        val response = request("GET", url)
        requireSuccess(response, "Không thể đọc danh sách Vault trên OneDrive.")
        val json = JSONObject(response.body.toString(Charsets.UTF_8))
        val values = json.optJSONArray("value") ?: JSONArray()
        val objects = buildList {
            for (i in 0 until values.length()) {
                val item = values.optJSONObject(i) ?: continue
                val name = item.optString("name")
                if (!name.matches(OBJECT_FILE_PATTERN)) continue
                val id = name.removeSuffix(OBJECT_SUFFIX)
                val modified = item.optString("lastModifiedDateTime").takeIf { it.isNotBlank() }
                    ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
                add(RemoteObject(id, item.optString("eTag").takeIf { it.isNotBlank() },
                    item.optLong("size"), modified, item.optString("id").takeIf { it.isNotBlank() }))
            }
        }
        ObjectPage(objects, json.optString("@odata.nextLink").takeIf { it.isNotBlank() && it != "null" })
    }

    /**
     * Reads one Graph delta page. Pass null to start a fresh delta enumeration;
     * otherwise pass the opaque nextLink/deltaLink returned by the previous page.
     * The caller must persist the final deltaLink only after every page is applied.
     */
    suspend fun listDeltaPage(link: String? = null): GraphDeltaPage = withContext(Dispatchers.IO) {
        val folderId = ensureFolder()
        val url = link?.also(::requireGraphUrl)
            ?: "$GRAPH_ROOT/me/drive/items/$folderId/delta?\$select=id,name,size,lastModifiedDateTime,eTag,file"
        val response = request("GET", url)
        // A 404 on the initial endpoint is a real folder/resource error. Only a
        // previously-issued opaque checkpoint can be classified as expired here.
        if (link != null && (response.status == 410 || response.status == 404 || isExpiredDeltaError(response))) {
            throw GraphDeltaLinkExpiredException("Checkpoint Graph Delta đã hết hạn hoặc không còn hợp lệ.")
        }
        requireSuccess(response, "Không thể đọc thay đổi Vault trên OneDrive.")
        val json = JSONObject(response.body.toString(Charsets.UTF_8))
        val values = json.optJSONArray("value") ?: JSONArray()
        val upserts = mutableListOf<RemoteObject>()
        val deletedItemIds = mutableListOf<String>()
        for (i in 0 until values.length()) {
            val item = values.optJSONObject(i) ?: continue
            val graphItemId = item.optString("id").takeIf { it.isNotBlank() }
            if (item.optJSONObject("deleted") != null) {
                // Graph deletion facets are keyed by driveItem ID. They may omit
                // name, so resolve them against the persisted catalog snapshot.
                if (graphItemId != null) deletedItemIds += graphItemId
                continue
            }
            val name = item.optString("name")
            if (!name.matches(OBJECT_FILE_PATTERN)) continue
            val objectId = name.removeSuffix(OBJECT_SUFFIX)
            val modified = item.optString("lastModifiedDateTime").takeIf { it.isNotBlank() }
                ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            upserts += RemoteObject(
                objectId,
                item.optString("eTag").takeIf { it.isNotBlank() },
                item.optLong("size"),
                modified,
                graphItemId
            )
        }
        val next = json.optString("@odata.nextLink").takeIf { it.isNotBlank() && it != "null" }
        val delta = json.optString("@odata.deltaLink").takeIf { it.isNotBlank() && it != "null" }
        require(next == null || delta == null) { "Graph Delta trả đồng thời nextLink và deltaLink." }
        GraphDeltaPage(upserts, deletedItemIds.distinct(), next, delta)
    }

    /** Stable local cache scope; neither access tokens nor plaintext account data are persisted. */
    suspend fun deltaScope(): String = withContext(Dispatchers.IO) {
        val folderId = ensureFolder()
        val driveId = cachedDriveId ?: run {
            val response = request("GET", "$GRAPH_ROOT/me/drive?\$select=id")
            requireSuccess(response, "Không thể xác định OneDrive đang kết nối.")
            JSONObject(response.body.toString(Charsets.UTF_8)).getString("id")
                .also { cachedDriveId = it }
        }
        "$driveId:$folderId"
    }

    private fun isExpiredDeltaError(response: GraphHttpResponse): Boolean {
        if (response.status != 400) return false
        val code = runCatching {
            JSONObject(response.body.toString(Charsets.UTF_8))
                .optJSONObject("error")?.optString("code").orEmpty()
        }.getOrDefault("")
        return code.equals("syncStateNotFound", true) ||
            code.equals("resyncRequired", true) ||
            code.equals("invalidSyncState", true)
    }

    override suspend fun uploadObject(
        objectId: String,
        ciphertext: ByteArray,
        contentType: String
    ): RemoteObject = withContext(Dispatchers.IO) {
        requireObjectId(objectId)
        require(ciphertext.isNotEmpty()) { "Không thể tải lên object rỗng." }
        require(ciphertext.size <= SIMPLE_UPLOAD_LIMIT) {
            "Object vượt giới hạn tải lên an toàn hiện tại; upload session sẽ được bổ sung cho file lớn."
        }
        val folderId = ensureFolder()
        val fileName = fileName(objectId)
        val url = "$GRAPH_ROOT/me/drive/items/$folderId:/${encodePathSegment(fileName)}:/content"
        val response = request("PUT", url, ciphertext, contentType)
        requireSuccess(response, "Không thể tải object mã hóa lên OneDrive.")
        val item = JSONObject(response.body.toString(Charsets.UTF_8))
        val modified = item.optString("lastModifiedDateTime").takeIf { it.isNotBlank() }
            ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        RemoteObject(objectId, item.optString("eTag").takeIf { it.isNotBlank() },
            item.optLong("size", ciphertext.size.toLong()), modified)
    }

    override suspend fun downloadObject(objectId: String): ByteArray = withContext(Dispatchers.IO) {
        requireObjectId(objectId)
        ensureFolder()
        val url = "$GRAPH_ROOT/me/drive/root:/${encodePathSegment(folderName)}/${encodePathSegment(fileName(objectId))}:/content"
        val response = request("GET", url, diagnose = false)
        if (response.status == 404) {
            val kind = when {
                objectId.startsWith("m_") -> "manifest phiên họp"
                objectId.startsWith("d_") -> "dấu xóa"
                objectId.startsWith("c_") -> "chunk âm thanh"
                else -> "object Vault chưa phân loại"
            }
            onDiagnostic("Vault: OneDrive trả HTTP 404 khi tải $kind (ID …${objectId.takeLast(8)}); chuyển cho luồng đồng bộ xử lý tham chiếu cũ. Không xóa dữ liệu cuộc họp cục bộ.")
            throw GraphObjectNotFoundException(objectId, kind)
        }
        requireSuccess(response, "Không thể tải object mã hóa từ OneDrive.")
        response.body
    }

    override suspend fun deleteObject(objectId: String) = withContext(Dispatchers.IO) {
        requireObjectId(objectId)
        ensureFolder()
        val itemUrl = "$GRAPH_ROOT/me/drive/root:/${encodePathSegment(folderName)}/${encodePathSegment(fileName(objectId))}"
        val lookup = request("GET", itemUrl)
        if (lookup.status == 404) return@withContext
        requireSuccess(lookup, "Không thể tìm object cần xóa trên OneDrive.")
        val itemId = JSONObject(lookup.body.toString(Charsets.UTF_8)).getString("id")
        val deleted = request("DELETE", "$GRAPH_ROOT/me/drive/items/$itemId")
        if (deleted.status != 404) requireSuccess(deleted, "Không thể xóa object trên OneDrive.")
    }

    override suspend fun close() {
        // This provider is reused by a VaultSessionSync coordinator across import
        // and per-note uploads. There are no open sockets to release here; retain
        // the resolved folder ID so later operations do not repeat a Graph lookup.
        onDiagnostic(
            "Graph: Tổng lượt ${requestCount.get()}, tải xuống ${formatBytes(downloadedBytes.get())}, " +
                "tải lên ${formatBytes(uploadedBytes.get())}."
        )
    }

    private suspend fun ensureFolder(): String {
        cachedFolderId?.let { return it }
        val folderUrl = "$GRAPH_ROOT/me/drive/root:/${encodePathSegment(folderName)}"
        val existing = request("GET", folderUrl)
        if (existing.status in 200..299) {
            return JSONObject(existing.body.toString(Charsets.UTF_8)).getString("id")
                .also { cachedFolderId = it }
        }
        if (existing.status != 404) {
            requireSuccess(existing, "Không thể kiểm tra thư mục Vault trên OneDrive.")
        }
        val body = JSONObject()
            .put("name", folderName)
            .put("folder", JSONObject())
            .put("@microsoft.graph.conflictBehavior", "fail")
            .toString().toByteArray(Charsets.UTF_8)
        val created = request("POST", "$GRAPH_ROOT/me/drive/root/children", body, "application/json")
        if (created.status == 409) {
            val retry = request("GET", folderUrl)
            requireSuccess(retry, "Không thể mở thư mục Vault vừa được tạo.")
            return JSONObject(retry.body.toString(Charsets.UTF_8)).getString("id")
                .also { cachedFolderId = it }
        }
        requireSuccess(created, "Không thể tạo thư mục Vault trên OneDrive.")
        return JSONObject(created.body.toString(Charsets.UTF_8)).getString("id")
            .also { cachedFolderId = it }
    }

    private suspend fun request(
        method: String,
        url: String,
        body: ByteArray? = null,
        contentType: String = "application/octet-stream",
        diagnose: Boolean = true
    ): GraphHttpResponse {
        requireGraphUrl(url)
        val operation = when {
            method == "GET" && url.endsWith(":/content") -> "tải object mã hóa"
            method == "GET" && url.contains("/children?") -> "đọc trang danh mục object"
            method == "GET" && url.contains("/drive/root:/") -> "kiểm tra thư mục Vault"
            method == "PUT" -> "tải object mã hóa lên OneDrive"
            method == "POST" -> "tạo thư mục Vault"
            else -> "yêu cầu OneDrive"
        }
        // Auto Sync can be disabled while a previous request is in flight.
        // Do not start another Graph request after the persisted switch is OFF.
        if (!allowRequest()) throw CancellationException("Auto Sync đã tắt; dừng trước yêu cầu Graph tiếp theo.")
        if (diagnose) onDiagnostic("Graph: Bắt đầu $operation…")
        val startedAt = System.currentTimeMillis()
        return try {
            if (!allowRequest()) throw CancellationException("Auto Sync đã tắt; dừng trước yêu cầu Graph tiếp theo.")
            val token = accessToken()
            if (!allowRequest()) throw CancellationException("Auto Sync đã tắt; dừng trước yêu cầu Graph tiếp theo.")
            val response = http.execute(method, url, token, body, contentType)
            requestCount.incrementAndGet()
            downloadedBytes.addAndGet(response.body.size.toLong())
            if (body != null) uploadedBytes.addAndGet(body.size.toLong())
            val transfer = if (method.equals("GET", true)) {
                ", nhận ${formatBytes(response.body.size.toLong())}"
            } else if (body != null) {
                ", gửi ${formatBytes(body.size.toLong())}, nhận ${formatBytes(response.body.size.toLong())}"
            } else ""
            if (diagnose) onDiagnostic("Graph: $operation hoàn tất (HTTP ${response.status}, ${(System.currentTimeMillis() - startedAt) / 1000}s$transfer).")
            response
        } catch (failure: Exception) {
            onDiagnostic("Graph: $operation lỗi sau ${(System.currentTimeMillis() - startedAt) / 1000}s: ${failure.javaClass.simpleName}.")
            throw failure
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${"%.1f".format(java.util.Locale.US, bytes / 1024.0)} KB"
        else -> "${"%.2f".format(java.util.Locale.US, bytes / (1024.0 * 1024.0))} MB"
    }

    private fun requireSuccess(response: GraphHttpResponse, message: String) {
        if (response.status !in 200..299) {
            // Deliberately omit response body and request URL: Graph errors may contain identifiers.
            val detail = when (response.status) {
                401 -> "Phiên Microsoft hết hạn; hãy đăng nhập lại."
                403 -> "Tài khoản chưa được cấp quyền OneDrive cần thiết."
                429 -> "OneDrive đang giới hạn yêu cầu; hãy thử lại sau."
                in 500..599 -> "Dịch vụ OneDrive tạm thời gặp sự cố."
                else -> "Mã phản hồi HTTP ${response.status}."
            }
            throw IllegalStateException("$message $detail")
        }
    }

    private fun requireGraphUrl(value: String) {
        require(value.startsWith("$GRAPH_ROOT/")) { "Địa chỉ phân trang Graph không hợp lệ." }
    }

    private fun requireObjectId(value: String) {
        require(value.matches(OBJECT_ID_PATTERN)) { "Object ID phải là mã opaque an toàn." }
    }

    private fun fileName(objectId: String) = "$objectId$OBJECT_SUFFIX"

    private fun encodePathSegment(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    companion object {
        private const val GRAPH_ROOT = "https://graph.microsoft.com/v1.0"
        private const val DEFAULT_FOLDER = "MeetingNoteVault"
        private const val OBJECT_SUFFIX = ".mnv"
        private const val SIMPLE_UPLOAD_LIMIT = 4 * 1024 * 1024
        internal const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
        private val OBJECT_ID_PATTERN = Regex("[A-Za-z0-9_-]{16,128}")
        private val OBJECT_FILE_PATTERN = Regex("[A-Za-z0-9_-]{16,128}\\.mnv")
    }
}

class GraphObjectNotFoundException(val objectId: String, val objectKind: String) :
    IllegalStateException("OneDrive không tìm thấy $objectKind (ID …${objectId.takeLast(8)}). Danh mục Vault có thể đang chứa tham chiếu cũ; dữ liệu không bị tự động xóa.")

data class GraphDeltaPage(
    val upserts: List<RemoteObject>,
    val deletedItemIds: List<String>,
    val nextLink: String?,
    val deltaLink: String?
)

class GraphDeltaLinkExpiredException(message: String) : IllegalStateException(message)

data class GraphHttpResponse(val status: Int, val body: ByteArray)

fun interface GraphHttpClient {
    suspend fun execute(
        method: String,
        url: String,
        bearerToken: String,
        body: ByteArray?,
        contentType: String
    ): GraphHttpResponse
}

/** HTTPS-only default HTTP transport. Tokens and response bodies are never logged. */
class UrlConnectionGraphHttpClient : GraphHttpClient {
    override suspend fun execute(
        method: String,
        url: String,
        bearerToken: String,
        body: ByteArray?,
        contentType: String
    ): GraphHttpResponse = withContext(Dispatchers.IO) {
        require(url.startsWith("https://graph.microsoft.com/")) { "Chỉ cho phép Microsoft Graph HTTPS." }
        // Retry policy is centralized in RetryingGraphHttpClient so GET and
        // idempotent same-object PUT requests share one bounded policy.
        val maxAttempts = 1
        var lastFailure: IOException? = null
        for (attempt in 0 until maxAttempts) {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 20_000
                readTimeout = 35_000
                useCaches = false
                // Keep Graph HTTPS connections reusable across manifest reads.
                setRequestProperty("Authorization", "Bearer $bearerToken")
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", contentType)
                    setFixedLengthStreamingMode(body.size)
                }
            }
            var responseCompleted = false
            try {
                if (body != null) connection.outputStream.use { it.write(body) }
                val status = connection.responseCode
                val declaredLength = connection.getHeaderFieldLong("Content-Length", -1L)
                validateGraphResponseLength(declaredLength, OneDriveGraphStorageProvider.MAX_RESPONSE_BYTES)
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val bytes = stream?.use { input ->
                    readBoundedGraphResponse(input, OneDriveGraphStorageProvider.MAX_RESPONSE_BYTES)
                } ?: ByteArray(0)
                responseCompleted = true
                return@withContext GraphHttpResponse(status, bytes)
            } catch (failure: IOException) {
                lastFailure = failure
                if (attempt + 1 >= maxAttempts) throw failure
                // Short bounded backoff; cancellation still propagates through delay.
                delay(750L * (1L shl attempt))
            } finally {
                // Keep successful connections eligible for HttpURLConnection reuse.
                if (!responseCompleted) connection.disconnect()
            }
        }
        throw lastFailure ?: IOException("Microsoft Graph request failed.")
    }
}


/**
 * Reject a known oversized body before opening/allocating its response stream.
 * A missing or invalid Content-Length is handled by the streaming byte limit.
 */
internal fun validateGraphResponseLength(contentLength: Long, maxBytes: Int) {
    require(maxBytes > 0) { "Response limit must be positive." }
    if (contentLength > maxBytes.toLong()) {
        throw IOException("OneDrive response exceeds the safe ${maxBytes}-byte limit.")
    }
}

/**
 * Read a Graph response with a hard memory ceiling. Object downloads are bounded
 * by the Vault's simple-upload limit; JSON pages/manifests share the same guard
 * so an unexpectedly large or malformed response cannot exhaust app memory.
 */
internal fun readBoundedGraphResponse(input: InputStream, maxBytes: Int): ByteArray {
    require(maxBytes > 0) { "Response limit must be positive." }
    val output = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
    val buffer = ByteArray(16 * 1024)
    var total = 0
    try {
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            val count = if (read == 0) {
                val single = input.read()
                if (single < 0) break
                buffer[0] = single.toByte()
                1
            } else read
            if (count > maxBytes - total) {
                throw IOException("OneDrive response exceeds the safe ${maxBytes}-byte limit.")
            }
            output.write(buffer, 0, count)
            total += count
        }
        return output.toByteArray()
    } finally {
        buffer.fill(0)
    }
}
