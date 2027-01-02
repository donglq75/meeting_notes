package com.donglq.meetingnote.sync

import com.donglq.meetingnote.MeetingWorkspace
import com.donglq.meetingnote.legacyNoteItemId
import com.donglq.meetingnote.PersonalReviewNote
import com.donglq.meetingnote.SegmentAnnotation
import com.donglq.meetingnote.TimedMeetingNote
import com.donglq.meetingnote.TranscriptHighlight
import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject

/** Workspace JSON codec, merge, transcript recovery and canonical serialization for Vault sync. */

internal fun workspaceFromJson(root: JSONObject): MeetingWorkspace {
    val annotations = linkedMapOf<String, SegmentAnnotation>()
    root.optJSONObject("segmentAnnotations")?.let { obj ->
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optJSONObject(k) ?: continue
            annotations[k] = SegmentAnnotation(v.optString("note"), v.optString("category"),
                v.optBoolean("highlighted"), v.optString("hashtags"),
                v.optString("id").takeIf { it.isNotBlank() } ?: legacyNoteItemId("segment", k))
        }
    }
    fun array(name: String) = root.optJSONArray(name) ?: JSONArray()
    val timed = buildList { val a = array("timedNotes"); for (i in 0 until a.length()) {
        val x = a.optJSONObject(i) ?: continue
        add(TimedMeetingNote(x.optLong("timestampMs"), x.optString("text"),
            x.optString("id").takeIf { it.isNotBlank() }
                ?: legacyNoteItemId("timed-note", x.optLong("timestampMs").toString() + "|" + x.optString("text"), i)))
    } }
    val reviews = buildList { val a = array("personalReviewNotes"); for (i in 0 until a.length()) {
        val x = a.optJSONObject(i) ?: continue
        add(PersonalReviewNote(x.optString("quote"), x.optString("type"), x.optString("note"),
            x.optInt("anchorStart", -1), x.optInt("anchorEnd", -1), x.optString("anchorContext"),
            x.optString("id").takeIf { it.isNotBlank() } ?: legacyNoteItemId(
                "personal-note", x.optString("quote") + "|" + x.optString("type") + "|" + x.optString("note") + "|" +
                    x.optInt("anchorStart", -1) + "|" + x.optInt("anchorEnd", -1) + "|" + x.optString("anchorContext"), i)))
    } }
    val highlights = buildList { val a = array("transcriptHighlights"); for (i in 0 until a.length()) {
        val x = a.optJSONObject(i) ?: continue
        add(TranscriptHighlight(x.optInt("start"), x.optInt("end"), x.optString("colorHex"),
            x.optString("id").takeIf { it.isNotBlank() }
                ?: legacyNoteItemId("transcript-markup", x.optInt("start").toString() + "|" + x.optInt("end") + "|" + x.optString("colorHex"), i)))
    } }
    val deletedIds = buildSet {
        val ids = root.optJSONArray("deletedAnnotationIds") ?: JSONArray()
        for (i in 0 until ids.length()) ids.optString(i).takeIf { it.isNotBlank() }?.let(::add)
    }
    return MeetingWorkspace(root.optString("title"), root.optString("notes"), root.optString("keywords"),
        timed, annotations, reviews, highlights, deletedIds)
}

internal fun sortedSegmentAnnotations(annotations: Map<String, SegmentAnnotation>): Map<String, SegmentAnnotation> =
    annotations.toSortedMap()

internal fun recoverSingleRemoteTranscriptWhenLocalEmpty(
    local: List<TranscriptSegment>,
    remoteHeads: List<List<TranscriptSegment>>
): List<TranscriptSegment>? {
    if (local.isNotEmpty()) return null
    val nonEmptyCandidates = remoteHeads.filter { it.isNotEmpty() }.distinct()
    return nonEmptyCandidates.singleOrNull()
}

internal fun mergeWorkspacePayload(
    supplied: MeetingWorkspace,
    persisted: MeetingWorkspace
): MeetingWorkspace {
    val deleted = supplied.deletedAnnotationIds + persisted.deletedAnnotationIds
    val annotations = (persisted.segmentAnnotations + supplied.segmentAnnotations)
        .filterValues { it.id !in deleted }
    return MeetingWorkspace(
        title = supplied.title.ifBlank { persisted.title },
        notes = supplied.notes.ifBlank { persisted.notes },
        keywords = supplied.keywords.ifBlank { persisted.keywords },
        timedNotes = (persisted.timedNotes.filterNot { old -> supplied.timedNotes.any { it.id == old.id } } +
            supplied.timedNotes).filterNot { it.id in deleted },
        segmentAnnotations = annotations,
        personalReviewNotes = (persisted.personalReviewNotes.filterNot { old -> supplied.personalReviewNotes.any { it.id == old.id } } +
            supplied.personalReviewNotes).filterNot { it.id in deleted },
        transcriptHighlights = (persisted.transcriptHighlights.filterNot { old -> supplied.transcriptHighlights.any { it.id == old.id } } +
            supplied.transcriptHighlights).filterNot { it.id in deleted },
        deletedAnnotationIds = deleted
    )
}


/** Returns reusable immutable chunk IDs only when audio identity and every remote reference verify. */
internal fun reusableAudioChunkIds(
    remoteAudioFingerprint: String,
    localAudioFingerprint: String,
    candidateIds: List<String>,
    expectedChunkCount: Int,
    availableObjectIds: Set<String>
): List<String>? {
    if (remoteAudioFingerprint.isBlank() || remoteAudioFingerprint != localAudioFingerprint) return null
    if (candidateIds.size != expectedChunkCount || candidateIds.any { it.isBlank() }) return null
    if (candidateIds.any { it !in availableObjectIds }) return null
    return candidateIds
}

internal fun workspaceToJson(w: MeetingWorkspace) = JSONObject()
    .put("title", w.title).put("notes", w.notes).put("keywords", w.keywords)
    .put("timedNotes", JSONArray().apply { w.timedNotes.forEach {
        put(JSONObject().put("id", it.id).put("timestampMs", it.timestampMs).put("text", it.text))
    } })
    .put("segmentAnnotations", JSONObject().apply { sortedSegmentAnnotations(w.segmentAnnotations).forEach { (k, v) ->
        put(k, JSONObject().put("id", v.id).put("note", v.note).put("category", v.category)
            .put("highlighted", v.highlighted).put("hashtags", v.hashtags))
    } })
    .put("personalReviewNotes", JSONArray().apply { w.personalReviewNotes.forEach {
        put(JSONObject().put("id", it.id).put("quote", it.quote).put("type", it.type).put("note", it.note)
            .put("anchorStart", it.anchorStart).put("anchorEnd", it.anchorEnd)
            .put("anchorContext", it.anchorContext))
    } })
    .put("transcriptHighlights", JSONArray().apply { w.transcriptHighlights.forEach {
        put(JSONObject().put("id", it.id).put("start", it.start).put("end", it.end).put("colorHex", it.colorHex))
    } })
    .put("deletedAnnotationIds", JSONArray().apply { w.deletedAnnotationIds.sorted().forEach { put(it) } })


/** Previous canonical MN-SESSION-2 serializer: sorted map keys, but no item IDs. */
internal fun workspaceToPreIdentityJson(w: MeetingWorkspace) = JSONObject()
    .put("title", w.title).put("notes", w.notes).put("keywords", w.keywords)
    .put("timedNotes", JSONArray().apply { w.timedNotes.forEach {
        put(JSONObject().put("timestampMs", it.timestampMs).put("text", it.text))
    } })
    .put("segmentAnnotations", JSONObject().apply { sortedSegmentAnnotations(w.segmentAnnotations).forEach { (k, v) ->
        put(k, JSONObject().put("note", v.note).put("category", v.category)
            .put("highlighted", v.highlighted).put("hashtags", v.hashtags))
    } })
    .put("personalReviewNotes", JSONArray().apply { w.personalReviewNotes.forEach {
        put(JSONObject().put("quote", it.quote).put("type", it.type).put("note", it.note)
            .put("anchorStart", it.anchorStart).put("anchorEnd", it.anchorEnd)
            .put("anchorContext", it.anchorContext))
    } })
    .put("transcriptHighlights", JSONArray().apply { w.transcriptHighlights.forEach {
        put(JSONObject().put("start", it.start).put("end", it.end).put("colorHex", it.colorHex))
    } })


// Compatibility serializer for verifying fingerprints written before annotation keys were sorted.
internal fun workspaceToLegacyJson(w: MeetingWorkspace) = JSONObject()
    .put("title", w.title).put("notes", w.notes).put("keywords", w.keywords)
    .put("timedNotes", JSONArray().apply { w.timedNotes.forEach {
        put(JSONObject().put("timestampMs", it.timestampMs).put("text", it.text))
    } })
    .put("segmentAnnotations", JSONObject().apply { w.segmentAnnotations.forEach { (k, v) ->
        put(k, JSONObject().put("note", v.note).put("category", v.category)
            .put("highlighted", v.highlighted).put("hashtags", v.hashtags))
    } })
    .put("personalReviewNotes", JSONArray().apply { w.personalReviewNotes.forEach {
        put(JSONObject().put("quote", it.quote).put("type", it.type).put("note", it.note)
            .put("anchorStart", it.anchorStart).put("anchorEnd", it.anchorEnd)
            .put("anchorContext", it.anchorContext))
    } })
    .put("transcriptHighlights", JSONArray().apply { w.transcriptHighlights.forEach {
        put(JSONObject().put("start", it.start).put("end", it.end).put("colorHex", it.colorHex))
    } })
