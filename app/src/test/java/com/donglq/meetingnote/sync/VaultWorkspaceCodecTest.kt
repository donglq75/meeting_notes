package com.donglq.meetingnote.sync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultWorkspaceCodecTest {
    @Test
    fun decodesLegacyWorkspaceAndSynthesizesStableItemIds() {
        val json = JSONObject()
            .put("title", "Cuộc họp cũ")
            .put("notes", "Nội dung")
            .put("timedNotes", org.json.JSONArray().put(
                JSONObject().put("timestampMs", 1200L).put("text", "Quyết định")
            ))
            .put("segmentAnnotations", JSONObject().put(
                "segment-1", JSONObject().put("note", "Theo dõi").put("category", "action")
            ))
            .put("personalReviewNotes", org.json.JSONArray().put(
                JSONObject().put("quote", "Cần kiểm tra").put("type", "todo").put("note", "Tuần sau")
            ))
            .put("transcriptHighlights", org.json.JSONArray().put(
                JSONObject().put("start", 3).put("end", 12).put("colorHex", "#55B86A")
            ))

        val first = workspaceFromJson(json)
        val second = workspaceFromJson(JSONObject(json.toString()))

        assertEquals("Cuộc họp cũ", first.title)
        assertEquals("Nội dung", first.notes)
        assertEquals(first.timedNotes.map { it.id }, second.timedNotes.map { it.id })
        assertEquals(first.segmentAnnotations.mapValues { it.value.id }, second.segmentAnnotations.mapValues { it.value.id })
        assertEquals(first.personalReviewNotes.map { it.id }, second.personalReviewNotes.map { it.id })
        assertEquals(first.transcriptHighlights.map { it.id }, second.transcriptHighlights.map { it.id })
        assertTrue(first.timedNotes.single().id.isNotBlank())
        assertTrue(first.segmentAnnotations.getValue("segment-1").id.isNotBlank())
        assertTrue(first.personalReviewNotes.single().id.isNotBlank())
        assertTrue(first.transcriptHighlights.single().id.isNotBlank())
    }

    @Test
    fun decodesCurrentWorkspaceIdsWithoutChangingThem() {
        val json = JSONObject()
            .put("timedNotes", org.json.JSONArray().put(
                JSONObject().put("id", "timed-existing").put("timestampMs", 99L).put("text", "A")
            ))
            .put("segmentAnnotations", JSONObject().put(
                "segment-a", JSONObject().put("id", "annotation-existing").put("note", "B")
            ))
            .put("personalReviewNotes", org.json.JSONArray().put(
                JSONObject().put("id", "review-existing").put("quote", "C")
            ))
            .put("transcriptHighlights", org.json.JSONArray().put(
                JSONObject().put("id", "highlight-existing").put("start", 0).put("end", 1)
            ))

        val workspace = workspaceFromJson(json)

        assertEquals("timed-existing", workspace.timedNotes.single().id)
        assertEquals("annotation-existing", workspace.segmentAnnotations.getValue("segment-a").id)
        assertEquals("review-existing", workspace.personalReviewNotes.single().id)
        assertEquals("highlight-existing", workspace.transcriptHighlights.single().id)
    }

    @Test
    fun skipsMalformedArrayItemsAndIgnoresMissingCollections() {
        val json = JSONObject()
            .put("timedNotes", org.json.JSONArray().put("not-an-object").put(JSONObject().put("text", "valid")))
            .put("personalReviewNotes", org.json.JSONArray().put(JSONObject()))
            .put("transcriptHighlights", org.json.JSONArray().put(JSONObject()))
            .put("segmentAnnotations", JSONObject().put("bad", "not-an-object"))

        val workspace = workspaceFromJson(json)

        assertEquals(1, workspace.timedNotes.size)
        assertEquals(1, workspace.personalReviewNotes.size)
        assertEquals(1, workspace.transcriptHighlights.size)
        assertTrue(workspace.segmentAnnotations.isEmpty())
        assertTrue(workspace.deletedAnnotationIds.isEmpty())
        assertFalse(workspace.timedNotes.single().id.isBlank())
    }

    @Test
    fun currentCodecRoundTripPreservesWorkspacePayload() {
        val original = workspaceFromJson(
            JSONObject()
                .put("title", "Round trip")
                .put("notes", "Important")
                .put("keywords", "#sync")
                .put("timedNotes", org.json.JSONArray().put(
                    JSONObject().put("id", "t1").put("timestampMs", 42L).put("text", "At 42")
                ))
                .put("deletedAnnotationIds", org.json.JSONArray().put("deleted-1"))
        )

        val restored = workspaceFromJson(workspaceToJson(original))

        assertEquals(original, restored)
    }
}
