package com.donglq.meetingnote

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Append-only, per-item workspace change journal.
 *
 * The journal is local-first: a successful local save records an immutable event.
 * Cloud publication is handled by VaultSessionSync; failed uploads never remove
 * these events. Item IDs are stable across devices, while event IDs are unique.
 */
internal object WorkspaceMutationLedger {
    private const val PREFS = "workspace_mutation_ledger"
    private const val DEVICE_KEY = "device_id"

    private fun key(audioUri: String): String =
        MessageDigest.getInstance("SHA-256").digest(audioUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }

    private fun file(context: Context, audioUri: String): File =
        File(File(context.filesDir, "workspace_events").apply { mkdirs() }, "events_${key(audioUri)}.json")

    private fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(DEVICE_KEY, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(DEVICE_KEY, it).apply()
        }
    }

    private fun snapshot(workspace: MeetingWorkspace): JSONObject = JSONObject()
        .put("title", workspace.title)
        .put("notes", workspace.notes)
        .put("keywords", workspace.keywords)
        .put("timedNotes", JSONArray().apply { workspace.timedNotes.forEach {
            put(JSONObject().put("id", it.id).put("timestampMs", it.timestampMs).put("text", it.text))
        } })
        .put("personalReviewNotes", JSONArray().apply { workspace.personalReviewNotes.forEach {
            put(JSONObject().put("id", it.id).put("quote", it.quote).put("type", it.type).put("note", it.note)
                .put("anchorStart", it.anchorStart).put("anchorEnd", it.anchorEnd).put("anchorContext", it.anchorContext))
        } })
        .put("transcriptHighlights", JSONArray().apply { workspace.transcriptHighlights.forEach {
            put(JSONObject().put("id", it.id).put("start", it.start).put("end", it.end).put("colorHex", it.colorHex))
        } })
        .put("segmentAnnotations", JSONObject().apply { workspace.segmentAnnotations.forEach { (mapKey, item) ->
            put(mapKey, JSONObject().put("id", item.id).put("note", item.note).put("category", item.category)
                .put("highlighted", item.highlighted).put("hashtags", item.hashtags))
        } })
        .put("deletedAnnotationIds", JSONArray().apply { workspace.deletedAnnotationIds.sorted().forEach { put(it) } })

    private fun items(root: JSONObject): Map<String, Pair<String, JSONObject>> {
        val result = linkedMapOf<String, Pair<String, JSONObject>>()
        fun array(name: String, kind: String) {
            val values = root.optJSONArray(name) ?: JSONArray()
            for (i in 0 until values.length()) {
                val item = values.optJSONObject(i) ?: continue
                val id = item.optString("id")
                if (id.isNotBlank()) result["$kind:$id"] = kind to JSONObject(item.toString())
            }
        }
        array("timedNotes", "timed")
        array("personalReviewNotes", "review")
        array("transcriptHighlights", "highlight")
        root.optJSONObject("segmentAnnotations")?.let { values ->
            val keys = values.keys()
            while (keys.hasNext()) {
                val mapKey = keys.next()
                val item = values.optJSONObject(mapKey) ?: continue
                val id = item.optString("id")
                if (id.isNotBlank()) result["segment:$id"] = "segment" to
                    JSONObject(item.toString()).put("mapKey", mapKey)
            }
        }
        listOf("title", "notes", "keywords").forEach { field ->
            result["field:$field"] = "field" to JSONObject().put("field", field).put("value", root.optString(field))
        }
        return result
    }

    private fun transcriptFingerprint(context: Context, audioUri: String): String {
        val uriKey = key(audioUri)
        val draft = File(File(context.filesDir, "transcripts"), "draft_$uriKey.json")
        val text = runCatching {
            val root = JSONObject(readAtomicText(draft))
            val segments = root.optJSONArray("segments") ?: JSONArray()
            buildList {
                for (i in 0 until segments.length()) {
                    val item = segments.optJSONObject(i) ?: continue
                    item.optString("text").trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                }
            }.joinToString(" ")
        }.getOrDefault("")
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** Called only after a real workspace change has been detected, before atomic save. */
    fun appendChanges(context: Context, audioUri: String, previous: JSONObject?, workspace: MeetingWorkspace) {
        val currentItems = items(snapshot(workspace))
        val previousItems = previous?.let(::items).orEmpty()
        val keys = (previousItems.keys + currentItems.keys).toSortedSet()
        val journal = file(context, audioUri)
        val root = runCatching { JSONObject(readAtomicText(journal)) }.getOrDefault(JSONObject())
        val events = root.optJSONArray("events") ?: JSONArray()
        var clock = root.optLong("clock", 0L)
        val device = deviceId(context)
        val transcriptHash = transcriptFingerprint(context, audioUri)
        var added = 0
        for (itemKey in keys) {
            val before = previousItems[itemKey]
            val after = currentItems[itemKey]
            if (before?.second?.toString() == after?.second?.toString()) continue
            clock += 1L
            val kind = after?.first ?: before?.first ?: continue
            val event = JSONObject()
                .put("eventId", UUID.randomUUID().toString())
                .put("itemKey", itemKey)
                .put("kind", kind)
                .put("operation", if (after == null) "delete" else "upsert")
                .put("clock", clock)
                .put("deviceId", device)
                .put("occurredAt", System.currentTimeMillis())
                .put("transcriptFingerprint", if (kind == "highlight" || kind == "review") transcriptHash else "")
            if (after != null) event.put("payload", after.second)
            events.put(event)
            added++
        }
        if (added > 0) {
            writeAtomicText(journal, JSONObject().put("format", 1).put("clock", clock)
                .put("deviceId", device).put("events", events).toString())
            ActivityLog.record(context, "WORKSPACE_EVENT", "appended",
                details = mapOf("eventCount" to added, "journalEvents" to events.length()))
        }
    }

    fun fingerprint(events: JSONArray): String =
        MessageDigest.getInstance("SHA-256").digest(events.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun read(context: Context, audioUri: String): JSONArray {
        val root = runCatching { JSONObject(readAtomicText(file(context, audioUri))) }.getOrNull()
            ?: return JSONArray()
        return JSONArray(root.optJSONArray("events")?.toString() ?: "[]")
    }

    /** Merge event histories by immutable event ID; no event is discarded on conflict. */
    fun union(vararg histories: JSONArray): JSONArray {
        val byId = linkedMapOf<String, JSONObject>()
        histories.forEach { history ->
            for (i in 0 until history.length()) {
                val event = history.optJSONObject(i) ?: continue
                val id = event.optString("eventId")
                if (id.isNotBlank()) byId.putIfAbsent(id, JSONObject(event.toString()))
            }
        }
        return JSONArray().apply {
            byId.values.sortedWith(
                compareBy<JSONObject> { it.optLong("clock") }
                    .thenBy { it.optString("deviceId") }
                    .thenBy { it.optString("eventId") }
            ).forEach(::put)
        }
    }

    private fun fingerprintText(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * Replay the winning event for each item over the legacy snapshot union.
     * Wall-clock time orders actions from independent devices; logical clock,
     * device ID and event ID provide a deterministic tie-break for equal times.
     * Range-based items are applied only to the transcript revision they target.
     */
    fun apply(workspace: MeetingWorkspace, events: JSONArray, transcriptText: String): MeetingWorkspace {
        val transcriptHash = fingerprintText(transcriptText)
        val latest = linkedMapOf<String, JSONObject>()
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val key = event.optString("itemKey")
            if (key.isBlank()) continue
            val previous = latest[key]
            val newer = previous == null ||
                compareValuesBy(event, previous,
                    { it.optLong("occurredAt") },
                    { it.optLong("clock") },
                    { it.optString("deviceId") },
                    { it.optString("eventId") }) > 0
            if (newer) latest[key] = event
        }

        val timed = workspace.timedNotes.associateBy { it.id }.toMutableMap()
        val reviews = workspace.personalReviewNotes.associateBy { it.id }.toMutableMap()
        val highlights = workspace.transcriptHighlights.associateBy { it.id }.toMutableMap()
        val annotations = workspace.segmentAnnotations.toMutableMap()
        val deleted = workspace.deletedAnnotationIds.toMutableSet()
        var title = workspace.title
        var notes = workspace.notes
        var keywords = workspace.keywords

        latest.values.forEach { event ->
            val key = event.optString("itemKey")
            val kind = event.optString("kind")
            val id = key.substringAfter(':', "")
            val isDelete = event.optString("operation") == "delete"
            val payload = event.optJSONObject("payload") ?: JSONObject()
            when (kind) {
                "timed" -> if (isDelete) {
                    timed.remove(id); deleted += id
                } else {
                    timed[id] = TimedMeetingNote(payload.optLong("timestampMs"), payload.optString("text"), id)
                    deleted.remove(id)
                }
                "review" -> if (isDelete) {
                    reviews.remove(id); deleted += id
                } else {
                    val sameTranscript = event.optString("transcriptFingerprint") == transcriptHash
                    reviews[id] = PersonalReviewNote(
                        payload.optString("quote"), payload.optString("type"), payload.optString("note"),
                        if (sameTranscript) payload.optInt("anchorStart", -1) else -1,
                        if (sameTranscript) payload.optInt("anchorEnd", -1) else -1,
                        if (sameTranscript) payload.optString("anchorContext") else "",
                        id
                    )
                    deleted.remove(id)
                }
                "highlight" -> if (isDelete) {
                    highlights.remove(id); deleted += id
                } else if (event.optString("transcriptFingerprint") == transcriptHash) {
                    highlights[id] = TranscriptHighlight(
                        payload.optInt("start"), payload.optInt("end"), payload.optString("colorHex"), id
                    )
                    deleted.remove(id)
                }
                "segment" -> {
                    val existingKey = annotations.entries.firstOrNull { it.value.id == id }?.key
                    if (isDelete) {
                        if (existingKey != null) annotations.remove(existingKey)
                        deleted += id
                    } else {
                        val mapKey = payload.optString("mapKey").ifBlank { existingKey.orEmpty() }
                        if (mapKey.isNotBlank()) {
                            if (existingKey != null && existingKey != mapKey) annotations.remove(existingKey)
                            annotations[mapKey] = SegmentAnnotation(
                                payload.optString("note"), payload.optString("category"),
                                payload.optBoolean("highlighted"), payload.optString("hashtags"), id
                            )
                            deleted.remove(id)
                        }
                    }
                }
                "field" -> if (!isDelete) {
                    when (payload.optString("field")) {
                        "title" -> title = payload.optString("value")
                        "notes" -> notes = payload.optString("value")
                        "keywords" -> keywords = payload.optString("value")
                    }
                }
            }
        }
        return MeetingWorkspace(
            title = title,
            notes = notes,
            keywords = keywords,
            timedNotes = timed.values.sortedBy { it.timestampMs },
            segmentAnnotations = annotations,
            personalReviewNotes = reviews.values.toList(),
            transcriptHighlights = highlights.values.sortedWith(compareBy<TranscriptHighlight> { it.start }.thenBy { it.end }),
            deletedAnnotationIds = deleted
        )
    }

    /** Replace the journal with the authenticated remote history after a clean refresh.
     * The caller only uses this when the local Workspace snapshot matches its last
     * committed fingerprint, so retaining older local events would replay stale edits.
     */
    fun replaceFromRemote(context: Context, audioUri: String, events: JSONArray) {
        val remote = union(events)
        var clock = 0L
        for (i in 0 until remote.length()) {
            val event = remote.optJSONObject(i) ?: continue
            clock = maxOf(clock, event.optLong("clock"))
        }
        writeAtomicText(file(context, audioUri), JSONObject().put("format", 1).put("clock", clock)
            .put("deviceId", deviceId(context)).put("events", remote).toString())
    }

    /** Persist a merged journal only after the matching remote manifest is committed. */
    fun replace(context: Context, audioUri: String, events: JSONArray) {
        // Preserve mutations appended locally while the just-committed snapshot was
        // being saved (for example, legacy items promoted into the event journal).
        val merged = union(read(context, audioUri), events)
        var clock = 0L
        val device = deviceId(context)
        for (i in 0 until merged.length()) {
            val event = merged.optJSONObject(i) ?: continue
            clock = maxOf(clock, event.optLong("clock"))
        }
        writeAtomicText(file(context, audioUri), JSONObject().put("format", 1).put("clock", clock)
            .put("deviceId", device).put("events", merged).toString())
    }
}
