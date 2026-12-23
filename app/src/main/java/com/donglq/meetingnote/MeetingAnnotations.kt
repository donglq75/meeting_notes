package com.donglq.meetingnote

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import com.donglq.meetingnote.sync.exactMeetingDuplicateKey
import com.donglq.meetingnote.sync.stableMeetingNoteTitle

internal data class SegmentAnnotation(
    val note: String = "",
    val category: String = "",
    val highlighted: Boolean = false,
    val hashtags: String = ""
)

internal data class TimedMeetingNote(val timestampMs: Long, val text: String)

internal data class PersonalReviewNote(
    val quote: String,
    val type: String,
    val note: String,
    /** Stable anchor into the original ASR transcript; -1 means legacy/unresolved. */
    val anchorStart: Int = -1,
    val anchorEnd: Int = -1,
    val anchorContext: String = ""
)

internal data class TranscriptHighlight(val start: Int, val end: Int, val colorHex: String)

/** A reversible hidden range in the original transcript. Source text is never deleted. */
internal data class TranscriptHiddenRange(val start: Int, val end: Int)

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
    val hiddenTranscriptRanges: List<TranscriptHiddenRange> = emptyList()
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

private fun workspaceFile(context: Context, audioUri: String): File {
    val key = MessageDigest.getInstance("SHA-256")
        .digest(audioUri.toByteArray(Charsets.UTF_8))
        .take(12)
        .joinToString("") { "%02x".format(it) }
    return File(File(context.filesDir, "workspaces").apply { mkdirs() }, "meeting_" + key + ".json")
}

private fun listSavedMeetingSessionsRaw(context: Context): List<SavedMeetingSession> {
    val sessions = linkedMapOf<String, SavedMeetingSession>()
    val workspaceDirectory = File(context.filesDir, "workspaces")
    workspaceDirectory.listFiles()
        ?.filter { it.isFile && it.name.startsWith("meeting_") && it.extension == "json" }
        ?.forEach { file ->
            runCatching {
                val root = JSONObject(file.readText(Charsets.UTF_8))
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
                val root = JSONObject(file.readText(Charsets.UTF_8))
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
        ?.filter { it.isFile && it.extension.equals("m4a", ignoreCase = true) && it.length() > 0L }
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
            stableMeetingNoteTitle(workspace.title, session.audioName), workspace.notes, workspace.keywords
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
                annotations[key] = SegmentAnnotation(
                    note = item.optString("note"),
                    category = item.optString("category"),
                    highlighted = item.optBoolean("highlighted"),
                    hashtags = item.optString("hashtags")
                )
            }
        }
        val timedNotes = buildList {
            val items = root.optJSONArray("timedNotes") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val text = item.optString("text").trim()
                if (text.isNotEmpty()) add(TimedMeetingNote(item.optLong("timestampMs"), text))
            }
        }
        val transcriptHighlights = buildList {
            val items = root.optJSONArray("transcriptHighlights") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val start = item.optInt("start")
                val end = item.optInt("end")
                val color = item.optString("colorHex")
                if (start >= 0 && end > start && color.isNotBlank()) add(TranscriptHighlight(start, end, color))
            }
        }
        val hiddenTranscriptRanges = buildList {
            val items = root.optJSONArray("hiddenTranscriptRanges") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val start = item.optInt("start", -1)
                val end = item.optInt("end", -1)
                if (start >= 0 && end > start) add(TranscriptHiddenRange(start, end))
            }
        }
        val personalReviewNotes = buildList {
            val items = root.optJSONArray("personalReviewNotes") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                add(PersonalReviewNote(
                    item.optString("quote"), item.optString("type"), item.optString("note"),
                    item.optInt("anchorStart", -1), item.optInt("anchorEnd", -1), item.optString("anchorContext")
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
            hiddenTranscriptRanges = hiddenTranscriptRanges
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
        if (file.isFile) JSONObject(file.readText(Charsets.UTF_8)).optLong("createdAt", 0L) else 0L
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
                put(JSONObject().put("timestampMs", note.timestampMs).put("text", note.text))
            }
        })
        .put("transcriptHighlights", JSONArray().apply {
            workspace.transcriptHighlights.forEach { item ->
                put(JSONObject().put("start", item.start).put("end", item.end).put("colorHex", item.colorHex))
            }
        })
        .put("hiddenTranscriptRanges", JSONArray().apply {
            workspace.hiddenTranscriptRanges.forEach { item ->
                put(JSONObject().put("start", item.start).put("end", item.end))
            }
        })
        .put("personalReviewNotes", JSONArray().apply {
            workspace.personalReviewNotes.forEach { item ->
                put(JSONObject().put("quote", item.quote).put("type", item.type).put("note", item.note)
                    .put("anchorStart", item.anchorStart).put("anchorEnd", item.anchorEnd)
                    .put("anchorContext", item.anchorContext))
            }
        })
        .put("segmentAnnotations", JSONObject().apply {
            workspace.segmentAnnotations.forEach { (key, value) ->
                put(key, JSONObject()
                    .put("note", value.note)
                    .put("category", value.category)
                    .put("highlighted", value.highlighted)
                    .put("hashtags", value.hashtags))
            }
        })
    val serialized = root.toString()
    // Reopening an unchanged meeting must not touch its modified time.
    if (!file.isFile || file.readText(Charsets.UTF_8) != serialized) {
        file.writeText(serialized, Charsets.UTF_8)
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
