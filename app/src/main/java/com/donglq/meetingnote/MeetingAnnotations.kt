package com.donglq.meetingnote

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import com.donglq.meetingnote.sync.exactMeetingDuplicateKey
import com.donglq.meetingnote.sync.stableMeetingNoteTitle

internal fun newNoteItemId(): String = UUID.randomUUID().toString()

/** Deterministic IDs keep legacy records stable until their next atomic save. */
internal fun legacyNoteItemId(kind: String, payload: String, index: Int = 0): String =
    UUID.nameUUIDFromBytes("mnote-item-v1|$kind|$payload|$index".toByteArray(Charsets.UTF_8)).toString()

internal data class SegmentAnnotation(
    val note: String = "",
    val category: String = "",
    val highlighted: Boolean = false,
    val hashtags: String = "",
    val id: String = legacyNoteItemId("segment", "$note|$category|$highlighted|$hashtags")
)

internal data class TimedMeetingNote(
    val timestampMs: Long,
    val text: String,
    val id: String = legacyNoteItemId("timed-note", "$timestampMs|$text")
)

internal data class PersonalReviewNote(
    val quote: String,
    val type: String,
    val note: String,
    /** Stable anchor into the original ASR transcript; -1 means legacy/unresolved. */
    val anchorStart: Int = -1,
    val anchorEnd: Int = -1,
    val anchorContext: String = "",
    val id: String = legacyNoteItemId(
        "personal-note", "$quote|$type|$note|$anchorStart|$anchorEnd|$anchorContext"
    )
)

internal data class TranscriptHighlight(
    val start: Int,
    val end: Int,
    val colorHex: String,
    val id: String = legacyNoteItemId("transcript-markup", "$start|$end|$colorHex")
)

/** A reversible hidden range in the original transcript. Source text is never deleted. */
internal data class TranscriptHiddenRange(
    val start: Int,
    val end: Int,
    val id: String = legacyNoteItemId("hidden-range", "$start|$end")
)

/**
 * Returns true when valid hidden ranges cover nearly all characters of the
 * transcript. This is a safety check: stale/corrupt annotation offsets must
 * never make the entire source transcript disappear from the editor.
 */
internal fun transcriptIsEffectivelyHidden(
    text: String,
    ranges: List<TranscriptHiddenRange>
): Boolean {
    if (text.isEmpty() || ranges.isEmpty()) return false
    val valid = ranges.mapNotNull { range ->
        val start = range.start.coerceAtLeast(0)
        val end = range.end.coerceAtMost(text.length)
        if (start < end) start to end else null
    }.sortedBy { it.first }
    if (valid.isEmpty()) return false

    var coveredUntil = 0
    var coveredCharacters = 0
    for ((start, end) in valid) {
        if (end <= coveredUntil) continue
        coveredCharacters += end - maxOf(start, coveredUntil)
        coveredUntil = maxOf(coveredUntil, end)
    }
    // A stale range that leaves only a stray character is still a blank editor
    // from the user's perspective. Preserve ordinary partial hiding, but not
    // when 95% or more of the source would become invisible.
    return coveredCharacters.toDouble() / text.length >= 0.95
}

/** Keep valid partial hides, but never apply a set that would hide the whole source. */
internal fun hiddenTranscriptRangesForDisplay(
    text: String,
    ranges: List<TranscriptHiddenRange>
): List<TranscriptHiddenRange> {
    if (transcriptIsEffectivelyHidden(text, ranges)) return emptyList()
    return ranges.filter { it.start >= 0 && it.end > it.start && it.start < text.length }
        .mapNotNull { range ->
            val end = range.end.coerceAtMost(text.length)
            range.takeIf { end > it.start }?.copy(end = end)
        }
}

internal data class SavedMeetingSession(
    val audioUri: String,
    val audioName: String,
    val title: String,
    val noteCount: Int,
    val hasTranscript: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)

internal data class MeetingWorkspace(
    val title: String = "",
    val notes: String = "",
    val keywords: String = "",
    val timedNotes: List<TimedMeetingNote> = emptyList(),
    val segmentAnnotations: Map<String, SegmentAnnotation> = emptyMap(),
    val personalReviewNotes: List<PersonalReviewNote> = emptyList(),
    val transcriptHighlights: List<TranscriptHighlight> = emptyList(),
    val hiddenTranscriptRanges: List<TranscriptHiddenRange> = emptyList(),
    /** Item-level deletion ledger; unioned during sync so removed marks cannot resurrect. */
    val deletedAnnotationIds: Set<String> = emptySet()
)

internal fun meetingCreatedAt(audioName: String, audioUri: String): Long {
    val candidates = listOf(audioName, runCatching { Uri.parse(audioUri).lastPathSegment.orEmpty() }.getOrDefault(""))
    for (candidate in candidates) {
        val stamp = Regex("(\\d{8}_\\d{6})").find(candidate)?.groupValues?.getOrNull(1) ?: continue
        val parsed = runCatching {
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply { isLenient = false }.parse(stamp)?.time
        }.getOrNull()
        if (parsed != null && parsed > 0L) return parsed
    }
    val uri = runCatching { Uri.parse(audioUri) }.getOrNull()
    if (uri?.scheme == "file") {
        val modified = runCatching { File(uri.path.orEmpty()).lastModified() }.getOrDefault(0L)
        if (modified > 0L) return modified
    }
    return 0L
}

internal fun readAtomicText(file: File): String =
    AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }

internal fun writeAtomicText(file: File, text: String) {
    file.parentFile?.mkdirs()
    val atomic = AtomicFile(file)
    val output = atomic.startWrite()
    try {
        output.write(text.toByteArray(Charsets.UTF_8))
        output.fd.sync()
        atomic.finishWrite(output)
    } catch (error: Exception) {
        atomic.failWrite(output)
        throw error
    }
}

private fun workspaceFile(context: Context, audioUri: String): File {
    val key = MessageDigest.getInstance("SHA-256")
        .digest(audioUri.toByteArray(Charsets.UTF_8))
        .take(12)
        .joinToString("") { "%02x".format(it) }
    return File(File(context.filesDir, "workspaces").apply { mkdirs() }, "meeting_" + key + ".json")
}

/** Import a picked audio document into app-private storage using a deterministic source-URI identity. */
internal fun importExternalAudio(context: Context, sourceUri: Uri, displayName: String): File {
    require(sourceUri.scheme == "content" || sourceUri.scheme == "file") { "Nguồn audio không được hỗ trợ." }
    val sourceKey = MessageDigest.getInstance("SHA-256")
        .digest(sourceUri.toString().toByteArray(Charsets.UTF_8))
        .take(8).joinToString("") { "%02x".format(it) }
    val extension = displayName.substringAfterLast(".", "m4a").lowercase(Locale.US)
        .takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "m4a"
    val safeBase = displayName.substringBeforeLast(".", displayName)
        .replace(Regex("[^A-Za-z0-9_-]"), "_").trim('_').take(36).ifBlank { "Audio" }
    val directory = File(context.filesDir, "recordings").apply {
        if (!exists() && !mkdirs()) error("Không tạo được thư mục lưu audio nội bộ.")
    }
    val destination = File(directory, "Imported_${safeBase}_${sourceKey}.$extension")
    if (destination.isFile && destination.length() > 0L) return destination
    val temporary = File(directory, destination.name + ".tmp")
    try {
        val input = if (sourceUri.scheme == "file") {
            File(sourceUri.path ?: error("Đường dẫn audio không hợp lệ.")).inputStream()
        } else {
            context.contentResolver.openInputStream(sourceUri) ?: error("Không mở được tệp audio đã chọn.")
        }
        input.use { source -> temporary.outputStream().buffered().use { target -> source.copyTo(target) } }
        if (!temporary.isFile || temporary.length() <= 0L) error("Tệp audio nhập vào rỗng.")
        if (destination.exists() && !destination.delete()) error("Không thay thế được bản nhập audio tạm.")
        if (!temporary.renameTo(destination)) error("Không hoàn tất được việc nhập audio vào Mnote.")
    } catch (error: Exception) {
        temporary.delete()
        throw error
    }
    return destination
}

/** Re-key existing local workspace/transcript JSON when an external URI becomes an internal file URI. */
internal fun migrateSessionUri(context: Context, oldUri: String, newUri: String, newName: String) {
    if (oldUri == newUri) return
    fun migrate(source: File, destination: File, transcript: Boolean) {
        if (!source.isFile || destination.exists()) return
        runCatching {
            val root = JSONObject(readAtomicText(source))
            if (root.optString("audioUri") != oldUri) return@runCatching
            root.put("audioUri", newUri)
            if (transcript) root.put("audioName", newName)
            writeAtomicText(destination, root.toString())
            source.delete()
        }
    }
    fun keyedFile(folder: String, prefix: String): File {
        val key = MessageDigest.getInstance("SHA-256").digest(oldUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, folder), prefix + key + ".json")
    }
    fun targetFile(folder: String, prefix: String): File {
        val key = MessageDigest.getInstance("SHA-256").digest(newUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, folder), prefix + key + ".json")
    }
    migrate(keyedFile("workspaces", "meeting_"), targetFile("workspaces", "meeting_"), false)
    migrate(keyedFile("transcripts", "draft_"), targetFile("transcripts", "draft_"), true)
}
private fun listSavedMeetingSessionsRaw(context: Context): List<SavedMeetingSession> {
    val sessions = linkedMapOf<String, SavedMeetingSession>()
    val workspaceDirectory = File(context.filesDir, "workspaces")
    workspaceDirectory.listFiles()
        ?.filter { it.isFile && it.name.startsWith("meeting_") && it.extension == "json" }
        ?.forEach { file ->
            runCatching {
                val root = JSONObject(readAtomicText(file))
                val audioUri = root.optString("audioUri").takeIf { it.isNotBlank() } ?: return@runCatching
                val uri = Uri.parse(audioUri)
                val audioName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                    ?: "Tệp âm thanh"
                val notes = root.optString("notes")
                sessions[audioUri] = SavedMeetingSession(
                    audioUri = audioUri,
                    audioName = audioName,
                    title = root.optString("title"),
                    noteCount = notes.lineSequence().count { it.isNotBlank() },
                    hasTranscript = false,
                    createdAt = root.optLong("createdAt", 0L).takeIf { it > 0L }
                        ?: meetingCreatedAt(audioName, audioUri).takeIf { it > 0L }
                        ?: file.lastModified(),
                    updatedAt = file.lastModified()
                )
            }
        }

    // Transcript drafts are also valid saved sessions. This includes recordings
    // that have completed ASR even if the user has not added highlights or notes.
    val transcriptDirectory = File(context.filesDir, "transcripts")
    transcriptDirectory.listFiles()
        ?.filter { it.isFile && it.name.startsWith("draft_") && it.extension == "json" }
        ?.forEach { file ->
            runCatching {
                val root = JSONObject(readAtomicText(file))
                val audioUri = root.optString("audioUri").takeIf { it.isNotBlank() } ?: return@runCatching
                val previous = sessions[audioUri]
                val segments = root.optJSONArray("segments")
                val hasTranscript = segments != null && segments.length() > 0
                val uri = Uri.parse(audioUri)
                val audioName = root.optString("audioName").takeIf { it.isNotBlank() }
                    ?: previous?.audioName
                    ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                    ?: "Tệp âm thanh"
                sessions[audioUri] = SavedMeetingSession(
                    audioUri = audioUri,
                    audioName = audioName,
                    title = previous?.title.orEmpty(),
                    noteCount = previous?.noteCount ?: 0,
                    hasTranscript = previous?.hasTranscript == true || hasTranscript,
                    createdAt = root.optLong("createdAt", 0L).takeIf { it > 0L }
                        ?: previous?.createdAt?.takeIf { it > 0L }
                        ?: meetingCreatedAt(audioName, audioUri).takeIf { it > 0L }
                        ?: file.lastModified(),
                    updatedAt = maxOf(previous?.updatedAt ?: 0L, file.lastModified())
                )
            }
        }

    // Include locally recorded audio even before the first transcript or note is saved.
    val recordingsDirectory = File(context.filesDir, "recordings")
    recordingsDirectory.listFiles()
        ?.filter { it.isFile && it.extension.lowercase(Locale.US) in setOf("m4a", "wav", "mp3", "aac", "flac", "ogg", "opus", "3gp", "mp4") && it.length() > 0L }
        ?.forEach { file ->
            val audioUri = Uri.fromFile(file).toString()
            if (audioUri !in sessions) {
                sessions[audioUri] = SavedMeetingSession(
                    audioUri = audioUri,
                    audioName = file.name,
                    title = "",
                    noteCount = 0,
                    hasTranscript = false,
                    createdAt = meetingCreatedAt(file.name, audioUri).takeIf { it > 0L } ?: file.lastModified(),
                    updatedAt = file.lastModified()
                )
            }
        }

    return sessions.values
        .filterNot { DeletedSessionStore.isDeletedUri(context, it.audioUri) }
        .sortedWith(compareByDescending<SavedMeetingSession> { it.createdAt }.thenByDescending { it.updatedAt })
}

/**
 * Enforce the note-level duplicate rule whenever the local catalogue is read.
 * The duplicate key is exact title + important-content text + hashtags; audio
 * and ASR transcript are intentionally irrelevant. Prefer the Vault-linked
 * record, then the oldest creation time, so cleanup preserves the stable link.
 */
internal fun consolidateExactNoteDuplicates(context: Context): Int {
    val sessions = listSavedMeetingSessionsRaw(context)
    val groups = sessions.mapNotNull { session ->
        val workspace = loadMeetingWorkspace(context, session.audioUri)
        exactMeetingDuplicateKey(
            stableMeetingNoteTitle(workspace.title, session.audioName), workspace.notes
        )?.let { it to session }
    }.groupBy({ it.first }, { it.second })
    var removed = 0
    for (duplicates in groups.values) {
        if (duplicates.size < 2) continue
        val canonical = duplicates.sortedWith(
            compareByDescending<SavedMeetingSession> {
                val hash = MessageDigest.getInstance("SHA-256")
                    .digest(it.audioUri.toByteArray(Charsets.UTF_8))
                    .take(12).joinToString("") { byte -> "%02x".format(byte) }
                File(File(context.filesDir, "session_sync"), "sync_$hash.json").isFile
            }.thenBy { it.createdAt }.thenBy { it.audioUri }
        ).first()
        duplicates.filterNot { it.audioUri == canonical.audioUri }.forEach { duplicate ->
            deleteSavedMeetingSession(context, duplicate.audioUri)
            removed++
        }
    }
    return removed
}

internal fun listSavedMeetingSessions(context: Context): List<SavedMeetingSession> {
    consolidateExactNoteDuplicates(context)
    return listSavedMeetingSessionsRaw(context)
}

internal fun loadMeetingWorkspace(context: Context, audioUri: String): MeetingWorkspace {
    val file = workspaceFile(context, audioUri)
    if (!file.isFile) return MeetingWorkspace()
    return runCatching {
        val root = JSONObject(file.readText(Charsets.UTF_8))
        if (root.optString("audioUri") != audioUri) return@runCatching MeetingWorkspace()
        val annotations = linkedMapOf<String, SegmentAnnotation>()
        val source = root.optJSONObject("segmentAnnotations")
        if (source != null) {
            val keys = source.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = source.optJSONObject(key) ?: continue
                val note = item.optString("note")
                val category = item.optString("category")
                val highlighted = item.optBoolean("highlighted")
                val hashtags = item.optString("hashtags")
                annotations[key] = SegmentAnnotation(
                    note = note,
                    category = category,
                    highlighted = highlighted,
                    hashtags = hashtags,
                    id = item.optString("id").takeIf { it.isNotBlank() }
                        ?: legacyNoteItemId("segment", key)
                )
            }
        }
        val timedNotes = buildList {
            val items = root.optJSONArray("timedNotes") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val text = item.optString("text").trim()
                if (text.isNotEmpty()) add(TimedMeetingNote(
                    item.optLong("timestampMs"), text,
                    item.optString("id").takeIf { it.isNotBlank() }
                        ?: legacyNoteItemId("timed-note", item.optLong("timestampMs").toString() + "|" + text, index)
                ))
            }
        }
        val transcriptHighlights = buildList {
            val items = root.optJSONArray("transcriptHighlights") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val start = item.optInt("start")
                val end = item.optInt("end")
                val color = item.optString("colorHex")
                if (start >= 0 && end > start && color.isNotBlank()) add(TranscriptHighlight(
                    start, end, color,
                    item.optString("id").takeIf { it.isNotBlank() }
                        ?: legacyNoteItemId("transcript-markup", "$start|$end|$color", index)
                ))
            }
        }
        val hiddenTranscriptRanges = buildList {
            val items = root.optJSONArray("hiddenTranscriptRanges") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val start = item.optInt("start", -1)
                val end = item.optInt("end", -1)
                if (start >= 0 && end > start) add(TranscriptHiddenRange(
                    start, end,
                    item.optString("id").takeIf { it.isNotBlank() }
                        ?: legacyNoteItemId("hidden-range", "$start|$end", index)
                ))
            }
        }
        val personalReviewNotes = buildList {
            val items = root.optJSONArray("personalReviewNotes") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                add(PersonalReviewNote(
                    item.optString("quote"), item.optString("type"), item.optString("note"),
                    item.optInt("anchorStart", -1), item.optInt("anchorEnd", -1), item.optString("anchorContext"),
                    item.optString("id").takeIf { it.isNotBlank() }
                        ?: legacyNoteItemId("personal-note",
                            item.optString("quote") + "|" + item.optString("type") + "|" + item.optString("note") + "|" +
                                item.optInt("anchorStart", -1) + "|" + item.optInt("anchorEnd", -1) + "|" + item.optString("anchorContext"), index)
                ))
            }
        }
        MeetingWorkspace(
            title = root.optString("title"),
            notes = root.optString("notes"),
            keywords = root.optString("keywords"),
            timedNotes = timedNotes,
            segmentAnnotations = annotations,
            personalReviewNotes = personalReviewNotes,
            transcriptHighlights = transcriptHighlights,
            hiddenTranscriptRanges = hiddenTranscriptRanges,
            deletedAnnotationIds = buildSet {
                val ids = root.optJSONArray("deletedAnnotationIds") ?: JSONArray()
                for (i in 0 until ids.length()) ids.optString(i).takeIf { it.isNotBlank() }?.let(::add)
            }
        )
    }.getOrDefault(MeetingWorkspace())
}

internal fun saveMeetingWorkspace(
    context: Context,
    audioUri: String,
    workspace: MeetingWorkspace,
    createdAt: Long? = null
) {
    val file = workspaceFile(context, audioUri)
    val existingCreatedAt = runCatching {
        if (file.isFile) JSONObject(AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }).optLong("createdAt", 0L) else 0L
    }.getOrDefault(0L)
    val audioName = Uri.parse(audioUri).lastPathSegment.orEmpty()
    val stableCreatedAt = createdAt?.takeIf { it > 0L }
        ?: existingCreatedAt.takeIf { it > 0L }
        ?: meetingCreatedAt(audioName, audioUri).takeIf { it > 0L }
        ?: System.currentTimeMillis()
    val root = JSONObject()
        .put("audioUri", audioUri)
        .put("createdAt", stableCreatedAt)
        .put("title", workspace.title)
        .put("notes", workspace.notes)
        .put("keywords", workspace.keywords)
        .put("timedNotes", JSONArray().apply {
            workspace.timedNotes.forEach { note ->
                put(JSONObject().put("id", note.id).put("timestampMs", note.timestampMs).put("text", note.text))
            }
        })
        .put("transcriptHighlights", JSONArray().apply {
            workspace.transcriptHighlights.forEach { item ->
                put(JSONObject().put("id", item.id).put("start", item.start).put("end", item.end).put("colorHex", item.colorHex))
            }
        })
        .put("hiddenTranscriptRanges", JSONArray().apply {
            workspace.hiddenTranscriptRanges.forEach { item ->
                put(JSONObject().put("id", item.id).put("start", item.start).put("end", item.end))
            }
        })
        .put("personalReviewNotes", JSONArray().apply {
            workspace.personalReviewNotes.forEach { item ->
                put(JSONObject().put("id", item.id).put("quote", item.quote).put("type", item.type).put("note", item.note)
                    .put("anchorStart", item.anchorStart).put("anchorEnd", item.anchorEnd)
                    .put("anchorContext", item.anchorContext))
            }
        })
        .put("segmentAnnotations", JSONObject().apply {
            workspace.segmentAnnotations.forEach { (key, value) ->
                put(key, JSONObject()
                    .put("id", value.id)
                    .put("note", value.note)
                    .put("category", value.category)
                    .put("highlighted", value.highlighted)
                    .put("hashtags", value.hashtags))
            }
        })
        .put("deletedAnnotationIds", JSONArray().apply {
            workspace.deletedAnnotationIds.sorted().forEach { put(it) }
        })
    val serialized = root.toString()
    // Reopening an unchanged meeting must not touch its modified time.
    val existing = runCatching { readAtomicText(file) }.getOrNull()
    if (existing != serialized) {
        writeAtomicText(file, serialized)
    }
}

/**
 * Re-anchor a character range after ASR regenerates the transcript.
 * Exact quote matches are preferred; surrounding context disambiguates repeats.
 * A null result is deliberate: never attach a mark to unrelated words.
 */
internal fun reanchorTranscriptRange(
    oldText: String, newText: String, start: Int, end: Int, contextChars: Int = 48
): IntRange? {
    if (start < 0 || end <= start || end > oldText.length) return null
    val quote = oldText.substring(start, end)
    if (quote.isBlank()) return null
    if (oldText == newText) return start until end
    val before = oldText.substring((start - contextChars).coerceAtLeast(0), start)
    val after = oldText.substring(end, (end + contextChars).coerceAtMost(oldText.length))
    val candidates = mutableListOf<Int>()
    var cursor = 0
    while (cursor <= newText.length - quote.length) {
        val found = newText.indexOf(quote, cursor)
        if (found < 0) break
        candidates += found
        cursor = found + 1
    }
    if (candidates.isEmpty()) return null
    if (candidates.size == 1) return candidates.single() until (candidates.single() + quote.length)
    fun suffix(a: String, b: String): Int {
        var n = 0
        while (n < a.length && n < b.length && a[a.length - 1 - n] == b[b.length - 1 - n]) n++
        return n
    }
    fun prefix(a: String, b: String): Int {
        var n = 0
        while (n < a.length && n < b.length && a[n] == b[n]) n++
        return n
    }
    val ranked = candidates.map { at ->
        val left = newText.substring((at - contextChars).coerceAtLeast(0), at)
        val rightStart = at + quote.length
        val right = newText.substring(rightStart, (rightStart + contextChars).coerceAtMost(newText.length))
        at to (suffix(before, left) + prefix(after, right))
    }.sortedByDescending { it.second }
    val best = ranked.first()
    if (best.second <= 0 || best.second == ranked.getOrNull(1)?.second) {
        return if (start + quote.length <= newText.length &&
            newText.regionMatches(start, quote, 0, quote.length)) start until (start + quote.length) else null
    }
    return best.first until (best.first + quote.length)
}

internal fun reanchorTranscriptHighlights(
    oldText: String, newText: String, highlights: List<TranscriptHighlight>
): List<TranscriptHighlight> = highlights.map { item ->
    val range = reanchorTranscriptRange(oldText, newText, item.start, item.end)
    if (range == null) item.copy(start = -1, end = -1)
    else item.copy(start = range.first, end = range.last + 1)
}

internal fun reanchorHiddenTranscriptRanges(
    oldText: String, newText: String, ranges: List<TranscriptHiddenRange>
): List<TranscriptHiddenRange> = ranges.map { item ->
    val range = reanchorTranscriptRange(oldText, newText, item.start, item.end)
    if (range == null) item.copy(start = -1, end = -1)
    else item.copy(start = range.first, end = range.last + 1)
}

internal fun reanchorPersonalReviewNotes(
    oldText: String, newText: String, notes: List<PersonalReviewNote>
): List<PersonalReviewNote> = notes.map { note ->
    val range = reanchorTranscriptRange(oldText, newText, note.anchorStart, note.anchorEnd)
        ?: note.quote.takeIf { it.isNotBlank() }?.let { quote ->
            val first = newText.indexOf(quote)
            if (first >= 0 && newText.indexOf(quote, first + 1) < 0) first until (first + quote.length) else null
        }
    if (range == null) note else {
        val start = range.first
        val end = range.last + 1
        val left = newText.substring((start - 36).coerceAtLeast(0), start)
        val right = newText.substring(end, (end + 36).coerceAtMost(newText.length))
        note.copy(anchorStart = start, anchorEnd = end, anchorContext = left + note.quote + right)
    }
}

internal fun segmentAnnotationKey(startMs: Long, endMs: Long): String = "${startMs}_${endMs}"


/** Removes one local meeting's editable data and app-owned recording only. */
internal fun deleteSavedMeetingSession(context: Context, audioUri: String) {
    val key = MessageDigest.getInstance("SHA-256")
        .digest(audioUri.toByteArray(Charsets.UTF_8))
        .take(12).joinToString("") { "%02x".format(it) }
    File(File(context.filesDir, "workspaces"), "meeting_${key}.json").delete()
    File(File(context.filesDir, "transcripts"), "draft_${key}.json").delete()
    File(File(context.filesDir, "session_sync"), "sync_${key}.json").delete()

    val uri = Uri.parse(audioUri)
    if (uri.scheme == "file") {
        val recordings = File(context.filesDir, "recordings").canonicalFile
        val candidate = File(uri.path ?: return).canonicalFile
        if (candidate.isFile && candidate.canonicalPath.startsWith(recordings.canonicalPath + File.separator)) {
            candidate.delete()
        }
    }
}