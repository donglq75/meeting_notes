package com.donglq.meetingnote

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes a complete session under the user-authorized Music folder using SAF.
 * The user grants access to Music once; no broad storage permission is required.
 */
internal fun syncPublicSessionFiles(
    context: Context,
    musicTreeUri: Uri,
    audioUri: Uri,
    audioName: String,
    workspace: MeetingWorkspace,
    segments: List<TranscriptSegment>
): String {
    val resolver = context.contentResolver
    val musicRoot = DocumentFile.fromTreeUri(context, musicTreeUri)
        ?: error("Không mở được thư mục đã chọn. Hãy cấp quyền lại cho thư mục Music.")
    if (!musicRoot.isDirectory) error("Vị trí đã chọn không phải thư mục.")
    if (!musicRoot.name.equals("Music", ignoreCase = true)) {
        error("Bạn hãy chọn đúng thư mục Music của bộ nhớ trong, không chọn thư mục con.")
    }

    // One date folder per day. Each meeting gets a single HHmmss_title folder.
    // Keep old per-session folders untouched; new saves use the compact date layout.
    val sessionKey = java.security.MessageDigest.getInstance("SHA-256")
        .digest(audioUri.toString().toByteArray(Charsets.UTF_8))
        .take(12).joinToString("") { "%02x".format(it) }
    val preferences = context.getSharedPreferences("meetingnote_storage", Context.MODE_PRIVATE)
    val datePreferenceKey = "session_date_$sessionKey"
    val folderPreferenceKey = "session_folder_$sessionKey"
    val existingDate = preferences.getString(datePreferenceKey, null)
    val existingFolder = preferences.getString(folderPreferenceKey, null)
    val sourceDate = if (audioUri.scheme == "file") {
        runCatching {
            val modified = File(audioUri.path ?: "").lastModified()
            if (modified > 0L) Date(modified) else Date()
        }.getOrDefault(Date())
    } else Date()
    val dateFolderName = existingDate ?: SimpleDateFormat("yyyyMMdd", Locale.US).format(sourceDate)
    val timePrefix = SimpleDateFormat("HHmmss", Locale.US).format(sourceDate)
    val titleForFolder = workspace.title.ifBlank { audioName.substringBeforeLast('.') }
        .replace(Regex("[^A-Za-z0-9가-힣_-]"), "_")
        .trim('_').take(48).ifBlank { "MeetingNote" }
    val sessionFolderName = existingFolder ?: "${timePrefix}_${titleForFolder}"
    if (existingDate == null || existingFolder == null) {
        preferences.edit().putString(datePreferenceKey, dateFolderName)
            .putString(folderPreferenceKey, sessionFolderName).apply()
    }

    val mnoteFolder = musicRoot.findFile("mnote")?.takeIf { it.isDirectory }
        ?: musicRoot.createDirectory("mnote")
        ?: error("Android không tạo được thư mục Music/mnote.")
    val dateFolder = mnoteFolder.findFile(dateFolderName)?.takeIf { it.isDirectory }
        ?: mnoteFolder.createDirectory(dateFolderName)
        ?: error("Android không tạo được thư mục ngày $dateFolderName.")
    val sessionFolder = dateFolder.findFile(sessionFolderName)?.takeIf { it.isDirectory }
        ?: dateFolder.createDirectory(sessionFolderName)
        ?: error("Android không tạo được thư mục phiên $sessionFolderName.")

    val safeAudioName = audioName.substringAfterLast('/').substringAfterLast('\\')
        .takeIf { it.isNotBlank() } ?: "MeetingNote_$timePrefix.m4a"
    val audioMime = resolver.getType(audioUri)?.takeIf { it.startsWith("audio/") } ?: "audio/mp4"
    val audioFile = findOrCreateFile(sessionFolder, safeAudioName, audioMime)
    if ((audioFile.length() ?: 0L) <= 0L) {
        writeDocument(context, audioFile) { output ->
            val input = if (audioUri.scheme == "file") {
                FileInputStream(File(audioUri.path ?: error("Không xác định được đường dẫn audio nguồn.")))
            } else {
                resolver.openInputStream(audioUri) ?: error("Android không mở được tệp audio nguồn.")
            }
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
            workspace.personalReviewNotes.forEach {
                put(JSONObject().put("quote", it.quote).put("type", it.type).put("note", it.note)
                    .put("anchorStart", it.anchorStart).put("anchorEnd", it.anchorEnd)
                    .put("anchorContext", it.anchorContext))
            }
        })
        .put("transcriptHighlights", JSONArray().apply {
            workspace.transcriptHighlights.forEach {
                put(JSONObject().put("start", it.start).put("end", it.end).put("colorHex", it.colorHex))
            }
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

    writeText(context, sessionFolder, "MeetingNote.json", "application/json", workspaceJson.toString())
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
    writeText(context, sessionFolder, "GhiChu.txt", "text/plain", readableNotes)

    if (segments.isNotEmpty()) {
        val transcriptJson = JSONObject()
            .put("audioName", safeAudioName)
            .put("segments", JSONArray().apply {
                segments.forEach { segment ->
                    put(JSONObject().put("startMs", segment.startMs).put("endMs", segment.endMs)
                        .put("text", segment.text).put("speakerId", segment.speakerId))
                }
            })
        writeText(context, sessionFolder, "Transcript.json", "application/json", transcriptJson.toString())
        writeText(context, sessionFolder, "Transcript.txt", "text/plain",
            segments.joinToString(" ") { it.text.trim() })
    }
    return "Đã lưu vào Music/mnote/$dateFolderName/$sessionFolderName/"
}

private fun findOrCreateFile(
    folder: DocumentFile,
    name: String,
    mimeType: String
): DocumentFile = folder.findFile(name)?.takeIf { it.isFile }
    ?: folder.createFile(mimeType, name)
    ?: error("Không tạo được tệp $name trong thư mục phiên.")

private fun writeText(
    context: Context,
    folder: DocumentFile,
    name: String,
    mimeType: String,
    value: String
) {
    val file = findOrCreateFile(folder, name, mimeType)
    // SAF providers may update document timestamps on every write. Avoid touching
    // exported files when their readable content is already identical.
    val existing = runCatching {
        context.contentResolver.openInputStream(file.uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
    }.getOrNull()
    if (existing != value) {
        writeDocument(context, file) { output -> output.write(value.toByteArray(Charsets.UTF_8)) }
    }
}

private inline fun writeDocument(
    context: Context,
    file: DocumentFile,
    write: (java.io.OutputStream) -> Unit
) {
    context.contentResolver.openOutputStream(file.uri, "wt")?.use(write)
        ?: error("Không mở được tệp để ghi: ${file.name}")
}


/** Deletes only the exported folder for one meeting; leaves other meetings and date folders intact. */
internal fun deletePublicSessionFiles(context: Context, musicTreeUri: Uri?, audioUri: String) {
    val treeUri = musicTreeUri ?: return
    val key = java.security.MessageDigest.getInstance("SHA-256")
        .digest(audioUri.toByteArray(Charsets.UTF_8))
        .take(12).joinToString("") { "%02x".format(it) }
    val preferences = context.getSharedPreferences("meetingnote_storage", Context.MODE_PRIVATE)
    val dateName = preferences.getString("session_date_$key", null)
    val folderName = preferences.getString("session_folder_$key", null)
    if (dateName != null && folderName != null) {
        runCatching {
            val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@runCatching
            val mnote = root.findFile("mnote")?.takeIf { it.isDirectory } ?: return@runCatching
            val dateFolder = mnote.findFile(dateName)?.takeIf { it.isDirectory } ?: return@runCatching
            dateFolder.findFile(folderName)?.delete()
            if (dateFolder.listFiles().isEmpty()) dateFolder.delete()
        }
    }
    preferences.edit().remove("session_date_$key").remove("session_folder_$key").apply()
}


/** Deletes only the app-owned Music/mnote export tree after an explicit full-reset confirmation. */
internal fun deleteAllPublicSessionFiles(context: Context): Boolean {
    val preferences = context.getSharedPreferences("meetingnote_storage", Context.MODE_PRIVATE)
    val treeUri = preferences.getString("music_tree_uri", null)?.let(Uri::parse) ?: return false
    val root = DocumentFile.fromTreeUri(context, treeUri) ?: return false
    val mnote = root.findFile("mnote")?.takeIf { it.isDirectory } ?: return true
    fun deleteRecursively(document: DocumentFile) {
        if (document.isDirectory) document.listFiles().forEach(::deleteRecursively)
        if (!document.delete()) error("Không xóa được thư mục xuất Music/mnote.")
    }
    deleteRecursively(mnote)
    preferences.edit().apply {
        preferences.all.keys.filter { it.startsWith("session_date_") || it.startsWith("session_folder_") }
            .forEach(::remove)
    }.apply()
    return true
}
