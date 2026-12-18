package com.donglq.meetingnote

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Mirrors a locally recorded session into the user-visible Music/mnote folder.
 * The app's private workspace remains the working copy; this is a convenient,
 * offline file-manager copy for the user.
 */
internal fun syncPublicSessionFiles(
    context: Context,
    audioUri: Uri,
    audioName: String,
    workspace: MeetingWorkspace,
    segments: List<TranscriptSegment>
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    val sourceFile = if (audioUri.scheme == "file") audioUri.path?.let(::File)?.takeIf { it.isFile && it.length() > 0L } else null
    if (audioUri.scheme == "file" && sourceFile == null) return
    val sourceModified = sourceFile?.lastModified() ?: System.currentTimeMillis()
    val stamp = Regex("(\\d{8}_\\d{6})").find(audioName)?.groupValues?.get(1)
        ?.let { runCatching { SimpleDateFormat("yyMMdd_HHmmss", Locale.US).format(SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(it)!!) }.getOrNull() }
        ?: SimpleDateFormat("yyMMdd_HHmmss", Locale.US).format(Date(sourceModified))
    val relativePath = "Music/mnote/$stamp/"

    // Audio is copied once; later autosaves only refresh the small JSON companions.
    val audioTarget = findOrCreate(context, audioName, relativePath, "audio/mp4")
    if (audioTarget.second || runCatching { context.contentResolver.openFileDescriptor(audioTarget.first, "r")?.use { it.statSize } ?: 0L }.getOrDefault(0L) <= 0L) {
        writeMedia(context, audioTarget.first, audioTarget.second) { output ->
            val input = sourceFile?.let(::FileInputStream) ?: context.contentResolver.openInputStream(audioUri)
                ?: error("Không đọc được audio nguồn để sao lưu vào Music/mnote.")
            input.use { it.copyTo(output) }
        }
    }

    val workspaceJson = JSONObject()
        .put("title", workspace.title)
        .put("notes", workspace.notes)
        .put("keywords", workspace.keywords)
        .put("timedNotes", JSONArray().apply {
            workspace.timedNotes.forEach { put(JSONObject().put("timestampMs", it.timestampMs).put("text", it.text)) }
        })
        .put("personalReviewNotes", JSONArray().apply {
            workspace.personalReviewNotes.forEach { put(JSONObject().put("quote", it.quote).put("type", it.type).put("note", it.note)) }
        })
        .put("transcriptHighlights", JSONArray().apply {
            workspace.transcriptHighlights.forEach { put(JSONObject().put("start", it.start).put("end", it.end).put("colorHex", it.colorHex)) }
        })
        .put("hiddenTranscriptRanges", JSONArray().apply {
            workspace.hiddenTranscriptRanges.forEach { put(JSONObject().put("start", it.start).put("end", it.end)) }
        })
        .put("segmentAnnotations", JSONObject().apply {
            workspace.segmentAnnotations.forEach { (key, value) ->
                put(key, JSONObject().put("note", value.note).put("category", value.category)
                    .put("highlighted", value.highlighted).put("hashtags", value.hashtags))
            }
        })
    writeNamedJson(context, "MeetingNote.json", relativePath, workspaceJson.toString())
    val readableNotes = buildString {
        if (workspace.title.isNotBlank()) appendLine(workspace.title).appendLine()
        appendLine("NỘI DUNG QUAN TRỌNG")
        appendLine(workspace.notes.ifBlank { "(Chưa có nội dung chính)" }).appendLine()
        appendLine("HASHTAGS")
        appendLine(workspace.keywords.ifBlank { "(Chưa có hashtag)" })
        if (workspace.timedNotes.isNotEmpty()) {
            appendLine().appendLine("GHI CHÚ THEO THỜI ĐIỂM")
            workspace.timedNotes.forEach { appendLine("[${it.timestampMs} ms] ${it.text}") }
        }
        if (workspace.personalReviewNotes.isNotEmpty()) {
            appendLine().appendLine("GHI CHÚ CÁ NHÂN")
            workspace.personalReviewNotes.forEach { appendLine("- ${it.quote}: ${it.note}") }
        }
    }
    writeNamedText(context, "GhiChu.txt", relativePath, readableNotes)

    if (segments.isNotEmpty()) {
        val transcriptJson = JSONObject()
            .put("audioName", audioName)
            .put("segments", JSONArray().apply {
                segments.forEach { segment ->
                    put(JSONObject().put("startMs", segment.startMs).put("endMs", segment.endMs)
                        .put("text", segment.text).put("speakerId", segment.speakerId))
                }
            })
        writeNamedJson(context, "Transcript.json", relativePath, transcriptJson.toString())
        writeNamedText(context, "Transcript.txt", relativePath, segments.joinToString(" ") { it.text.trim() })
    }
}

private fun writeNamedText(context: Context, name: String, relativePath: String, text: String) {
    val (uri, created) = findOrCreate(context, name, relativePath, "text/plain")
    writeMedia(context, uri, created) { output -> output.write(text.toByteArray(Charsets.UTF_8)) }
}

private fun writeNamedJson(context: Context, name: String, relativePath: String, text: String) {
    val (uri, created) = findOrCreate(context, name, relativePath, "application/json")
    writeMedia(context, uri, created) { output -> output.write(text.toByteArray(Charsets.UTF_8)) }
}

private fun findOrCreate(context: Context, name: String, relativePath: String, mimeType: String): Pair<Uri, Boolean> {
    val resolver = context.contentResolver
    val collection = MediaStore.Files.getContentUri("external")
    resolver.query(
        collection,
        arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
        arrayOf(name, relativePath),
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val id = cursor.getLong(0)
            return Uri.withAppendedPath(collection, id.toString()) to false
        }
    }
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values) ?: error("Không tạo được tệp trong Music/mnote.")
    return uri to true
}

private inline fun writeMedia(context: Context, uri: Uri, created: Boolean, write: (java.io.OutputStream) -> Unit) {
    val resolver = context.contentResolver
    resolver.openOutputStream(uri, "wt")?.use(write) ?: error("Không ghi được tệp phiên họp.")
    if (created) {
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }
}
