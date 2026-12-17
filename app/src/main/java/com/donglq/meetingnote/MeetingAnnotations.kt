package com.donglq.meetingnote

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class SegmentAnnotation(
    val note: String = "",
    val category: String = "",
    val highlighted: Boolean = false,
    val hashtags: String = ""
)

internal data class TimedMeetingNote(val timestampMs: Long, val text: String)

internal data class PersonalReviewNote(val quote: String, val type: String, val note: String)

internal data class TranscriptHighlight(val start: Int, val end: Int, val colorHex: String)

internal data class SavedMeetingSession(
    val audioUri: String,
    val audioName: String,
    val title: String,
    val noteCount: Int,
    val updatedAt: Long
)

internal data class MeetingWorkspace(
    val title: String = "",
    val notes: String = "",
    val keywords: String = "",
    val timedNotes: List<TimedMeetingNote> = emptyList(),
    val segmentAnnotations: Map<String, SegmentAnnotation> = emptyMap(),
    val personalReviewNotes: List<PersonalReviewNote> = emptyList(),
    val transcriptHighlights: List<TranscriptHighlight> = emptyList()
)

private fun workspaceFile(context: Context, audioUri: String): File {
    val key = MessageDigest.getInstance("SHA-256")
        .digest(audioUri.toByteArray(Charsets.UTF_8))
        .take(12)
        .joinToString("") { "%02x".format(it) }
    return File(File(context.filesDir, "workspaces").apply { mkdirs() }, "meeting_" + key + ".json")
}

internal fun listSavedMeetingSessions(context: Context): List<SavedMeetingSession> {
    val directory = File(context.filesDir, "workspaces")
    return directory.listFiles()
        ?.filter { it.isFile && it.name.startsWith("meeting_") && it.extension == "json" }
        ?.mapNotNull { file ->
            runCatching {
                val root = JSONObject(file.readText(Charsets.UTF_8))
                val audioUri = root.optString("audioUri").takeIf { it.isNotBlank() } ?: return@runCatching null
                val uri = Uri.parse(audioUri)
                val audioName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                    ?: "Tệp âm thanh"
                val notes = root.optString("notes")
                SavedMeetingSession(
                    audioUri = audioUri,
                    audioName = audioName,
                    title = root.optString("title"),
                    noteCount = notes.lineSequence().count { it.isNotBlank() },
                    updatedAt = file.lastModified()
                )
            }.getOrNull()
        }
        ?.sortedByDescending { it.updatedAt }
        ?: emptyList()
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
        val personalReviewNotes = buildList {
            val items = root.optJSONArray("personalReviewNotes") ?: JSONArray()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                add(PersonalReviewNote(item.optString("quote"), item.optString("type"), item.optString("note")))
            }
        }
        MeetingWorkspace(
            title = root.optString("title"),
            notes = root.optString("notes"),
            keywords = root.optString("keywords"),
            timedNotes = timedNotes,
            segmentAnnotations = annotations,
            personalReviewNotes = personalReviewNotes,
            transcriptHighlights = transcriptHighlights
        )
    }.getOrDefault(MeetingWorkspace())
}

internal fun saveMeetingWorkspace(context: Context, audioUri: String, workspace: MeetingWorkspace) {
    val root = JSONObject()
        .put("audioUri", audioUri)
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
        .put("personalReviewNotes", JSONArray().apply {
            workspace.personalReviewNotes.forEach { item ->
                put(JSONObject().put("quote", item.quote).put("type", item.type).put("note", item.note))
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
    workspaceFile(context, audioUri).writeText(root.toString(), Charsets.UTF_8)
}

internal fun segmentAnnotationKey(startMs: Long, endMs: Long): String = "${startMs}_${endMs}"
