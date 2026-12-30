package com.donglq.meetingnote.sync

import com.donglq.meetingnote.MeetingWorkspace
import com.donglq.meetingnote.PersonalReviewNote
import com.donglq.meetingnote.SegmentAnnotation
import com.donglq.meetingnote.TimedMeetingNote
import com.donglq.meetingnote.TranscriptHighlight
import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject

/** Pure workspace merge, transcript recovery and canonical JSON helpers for Vault sync. */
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
