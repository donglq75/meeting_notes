package com.donglq.meetingnote.asr

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Installs the pinned offline model into app-private storage.
 * The APK carries only a small manifest; model weights are fetched once and
 * retained across application updates in Context.filesDir.
 */
internal object GipformerModelStore {
    private const val MANIFEST_ASSET = "gipformer/MODEL_MANIFEST.json"
    private val allowedFiles = setOf(
        "encoder.int8.onnx",
        "decoder.int8.onnx",
        "joiner.int8.onnx",
        "tokens.txt"
    )

    suspend fun ensureInstalled(
        context: Context,
        onProgress: (Float) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val manifest = context.assets.open(MANIFEST_ASSET).bufferedReader().use { it.readText() }
            .let(::JSONObject)
        val version = manifest.getString("modelVersion")
        require(version.matches(Regex("[A-Za-z0-9._-]{1,100}"))) { "Phiên bản mô hình ASR không hợp lệ." }
        val baseUrl = manifest.getString("baseUrl").trimEnd('/')
        require(URL(baseUrl).protocol == "https" && URL(baseUrl).host == "huggingface.co") {
            "Nguồn tải mô hình ASR không được phép."
        }
        val entries = manifest.getJSONArray("files")
        require(entries.length() == allowedFiles.size) { "Danh mục mô hình ASR không đầy đủ." }
        val files = (0 until entries.length()).map { index ->
            val item = entries.getJSONObject(index)
            val name = item.getString("name")
            val hash = item.getString("sha256").lowercase()
            val size = item.getLong("size")
            require(name in allowedFiles && hash.matches(Regex("[a-f0-9]{64}")) && size > 0L) {
                "Thông tin tệp mô hình ASR không hợp lệ."
            }
            Triple(name, hash, size)
        }
        require(files.map { it.first }.toSet() == allowedFiles) { "Thiếu thành phần mô hình ASR." }

        val modelRoot = File(context.filesDir, "asr-models/gipformer").apply { mkdirs() }
        val directory = File(modelRoot, version).apply { mkdirs() }
        val totalBytes = files.sumOf { it.third }.coerceAtLeast(1L)
        var completedBytes = 0L
        for ((name, expectedHash, expectedSize) in files) {
            val destination = File(directory, name)
            if (destination.isFile && destination.length() == expectedSize &&
                sha256(destination) == expectedHash
            ) {
                completedBytes += expectedSize
                onProgress(completedBytes.toFloat() / totalBytes)
                continue
            }

            destination.delete()
            val partial = File(directory, "$name.part")
            partial.delete()
            val url = URL("$baseUrl/$name?download=true")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mnote-ASR-Model")
            }
            try {
                connection.connect()
                require(connection.responseCode in 200..299) {
                    "Không tải được mô hình ASR ($name): HTTP ${connection.responseCode}."
                }
                var fileBytes = 0L
                val digest = MessageDigest.getInstance("SHA-256")
                connection.inputStream.use { input ->
                    FileOutputStream(partial).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            fileBytes += count
                            onProgress(((completedBytes + fileBytes).toFloat() / totalBytes).coerceIn(0f, 1f))
                        }
                        output.fd.sync()
                    }
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                require(fileBytes == expectedSize && actualHash == expectedHash) {
                    "Mô hình ASR tải về không khớp checksum ($name). Tệp chưa được cài đặt."
                }
                if (destination.exists()) destination.delete()
                check(partial.renameTo(destination)) { "Không thể hoàn tất cài đặt mô hình ASR ($name)." }
                completedBytes += fileBytes
            } finally {
                connection.disconnect()
                if (partial.exists()) partial.delete()
            }
        }
        // Keep the previous version until the replacement is fully downloaded
        // and verified. Only then reclaim old Gipformer model directories.
        modelRoot.listFiles()?.filter { it.isDirectory && it.name != version }?.forEach { old ->
            old.deleteRecursively()
        }
        onProgress(1f)
        directory
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
