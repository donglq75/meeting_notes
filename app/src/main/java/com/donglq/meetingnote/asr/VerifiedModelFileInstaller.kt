package com.donglq.meetingnote.asr

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Shared, bounded installer for immutable model files.
 *
 * A destination is replaced only after the temporary download has passed both
 * the exact byte-count and SHA-256 checks. The caller owns manifest validation.
 */
internal object VerifiedModelFileInstaller {
    fun install(
        rawUrl: String,
        destination: File,
        expectedSize: Long,
        expectedSha256: String,
        allowedHosts: Set<String>,
        userAgent: String,
        readTimeoutMs: Int,
        onProgress: (Float) -> Unit = {}
    ) {
        require(expectedSize in 1L..2_000_000_000L) { "Kích thước mô hình không hợp lệ." }
        require(expectedSha256.matches(Regex("[a-fA-F0-9]{64}"))) {
            "SHA-256 mô hình không hợp lệ."
        }
        var currentUrl = URL(rawUrl)
        require(isAllowed(currentUrl, allowedHosts)) { "Nguồn tải mô hình không được phép." }
        if (isVerified(destination, expectedSize, expectedSha256)) {
            onProgress(1f)
            return
        }

        destination.parentFile?.mkdirs()
        val partial = File(destination.parentFile, destination.name + ".part")
        val backup = File(destination.parentFile, destination.name + ".previous")
        if (partial.exists()) partial.delete()
        if (backup.exists()) backup.delete()
        var connection: HttpURLConnection? = null
        try {
            var redirects = 0
            while (true) {
                connection = (currentUrl.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    this.readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", userAgent)
                }
                connection.connect()
                val status = connection.responseCode
                if (status in 300..399) {
                    require(redirects++ < MAX_REDIRECTS) { "Nguồn tải mô hình chuyển hướng quá nhiều lần." }
                    val location = connection.getHeaderField("Location")
                        ?: error("Nguồn tải mô hình chuyển hướng không hợp lệ.")
                    val redirectedUrl = URL(currentUrl, location)
                    require(isAllowed(redirectedUrl, allowedHosts)) {
                        "Đích chuyển hướng tải mô hình không được phép."
                    }
                    connection.disconnect()
                    connection = null
                    currentUrl = redirectedUrl
                    continue
                }
                require(status in 200..299) { "Không tải được mô hình: HTTP $status." }
                break
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            connection!!.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        require(bytes <= expectedSize) { "Tệp mô hình vượt quá kích thước công bố." }
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        onProgress((bytes.toFloat() / expectedSize).coerceIn(0f, 1f))
                    }
                    output.fd.sync()
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            require(bytes == expectedSize && actualHash.equals(expectedSha256, ignoreCase = true)) {
                "Tệp mô hình không khớp kích thước/SHA-256; bản cũ được giữ nguyên."
            }

            // Keep a recoverable copy until the verified replacement is in place.
            if (destination.exists()) {
                check(destination.renameTo(backup)) { "Không thể bảo toàn tệp mô hình cũ." }
            }
            try {
                check(partial.renameTo(destination)) { "Không thể hoàn tất cài đặt tệp mô hình." }
                if (backup.exists()) backup.delete()
            } catch (error: Throwable) {
                if (!destination.exists() && backup.exists()) backup.renameTo(destination)
                throw error
            }
            onProgress(1f)
        } finally {
            connection?.disconnect()
            if (partial.exists()) partial.delete()
            if (!destination.exists() && backup.exists()) backup.renameTo(destination)
        }
    }

    private fun isAllowed(url: URL, allowedHosts: Set<String>): Boolean =
        url.protocol.equals("https", ignoreCase = true) &&
            allowedHosts.any { url.host.equals(it, ignoreCase = true) }

    fun isVerified(file: File, expectedSize: Long, expectedSha256: String): Boolean {
        if (!file.isFile || file.length() != expectedSize) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expectedSha256, ignoreCase = true)
    }

    private const val MAX_REDIRECTS = 5
}
