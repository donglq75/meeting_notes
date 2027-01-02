package com.donglq.meetingnote

import android.content.Context

/** Builds a bounded, redacted diagnostic report for a failed Vault sync operation. */
internal fun buildSyncErrorDetails(
    context: Context,
    operation: String,
    error: Throwable
): String {
    val packageInfo = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0)
    }.getOrNull()
    val version = packageInfo?.let { info ->
        @Suppress("DEPRECATION") val versionCode = info.versionCode
        "${info.versionName ?: "unknown"} ($versionCode)"
    } ?: "unknown"
    val trace = error.stackTraceToString().lineSequence().take(45).joinToString("\n")
    return buildString {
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
