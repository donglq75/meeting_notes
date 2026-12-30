package com.donglq.meetingnote.asr

import android.content.Context
import org.json.JSONObject
import java.io.File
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
            VerifiedModelFileInstaller.install(
                rawUrl = "$baseUrl/$name?download=true",
                destination = destination,
                expectedSize = expectedSize,
                expectedSha256 = expectedHash,
                allowedHosts = setOf("huggingface.co"),
                userAgent = "Mnote-ASR-Model",
                readTimeoutMs = 60_000
            ) { fraction ->
                onProgress(((completedBytes + expectedSize * fraction).toFloat() / totalBytes).coerceIn(0f, 1f))
            }
            completedBytes += expectedSize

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

}
