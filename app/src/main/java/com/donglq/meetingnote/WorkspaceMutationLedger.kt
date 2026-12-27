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
        .put("deletedAnnotationIds", JSONArray().apply { workspace.deletedAnnotationIds.sorted().forEach(::put) })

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
            buildString {
                for (i in 0 until segments.length()) {
                    val item = segments.optJSONObject(i) ?: continue
                    append(item.optString("text")).append(' ')
                }
            }.trim()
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

    /** Persist a merged journal only after the matching remote manifest is committed. */
    fun replace(context: Context, audioUri: String, events: JSONArray) {
        var clock = 0L
        var device = deviceId(context)
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            clock = maxOf(clock, event.optLong("clock"))
            if (event.optString("deviceId") == device) device = event.optString("deviceId")
        }
        writeAtomicText(file(context, audioUri), JSONObject().put("format", 1).put("clock", clock)
            .put("deviceId", device).put("events", events).toString())
    }
}
