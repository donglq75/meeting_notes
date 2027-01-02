package com.donglq.meetingnote.sync

import com.donglq.meetingnote.MeetingWorkspace
import com.donglq.meetingnote.PersonalReviewNote
import com.donglq.meetingnote.TranscriptHighlight
import com.donglq.meetingnote.TranscriptHiddenRange
import com.donglq.meetingnote.TimedMeetingNote
import com.donglq.meetingnote.SegmentAnnotation
import com.donglq.meetingnote.legacyNoteItemId
import com.donglq.meetingnote.newNoteItemId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteItemIdentityTest {
    @Test fun newlyCreatedItemsReceiveDistinctOpaqueIds() {
        assertNotEquals(newNoteItemId(), newNoteItemId())
    }

    @Test fun legacyIdsAreDeterministicAndIndexDisambiguatesDuplicates() {
        val first = legacyNoteItemId("highlight", "12|24|#3988E8", 0)
        val repeat = legacyNoteItemId("highlight", "12|24|#3988E8", 0)
        val duplicate = legacyNoteItemId("highlight", "12|24|#3988E8", 1)
        assertEquals(first, repeat)
        assertNotEquals(first, duplicate)
    }

    @Test fun encryptedWorkspacePayloadCarriesEveryAnnotationIdAndDeletionLedger() {
        val workspace = MeetingWorkspace(
            title = "Test",
            notes = "Important line",
            timedNotes = listOf(TimedMeetingNote(1200L, "Timed note", "timed-id")),
            segmentAnnotations = mapOf(
                "1000_2000" to SegmentAnnotation("Decision", "decision", true, "#a", "segment-id")
            ),
            personalReviewNotes = listOf(
                PersonalReviewNote("quote", "Ghi chú", "detail", 1, 6, "context", "review-id")
            ),
            transcriptHighlights = listOf(TranscriptHighlight(1, 6, "#3988E8", "highlight-id")),
            hiddenTranscriptRanges = listOf(TranscriptHiddenRange(8, 12, "hidden-id")),
            deletedAnnotationIds = setOf("deleted-id")
        )

        val json = workspaceToJson(workspace)
        assertEquals("timed-id", json.getJSONArray("timedNotes").getJSONObject(0).getString("id"))
        assertEquals("segment-id", json.getJSONObject("segmentAnnotations").getJSONObject("1000_2000").getString("id"))
        assertEquals("review-id", json.getJSONArray("personalReviewNotes").getJSONObject(0).getString("id"))
        assertEquals("highlight-id", json.getJSONArray("transcriptHighlights").getJSONObject(0).getString("id"))
        assertEquals("hidden-id", json.getJSONArray("hiddenTranscriptRanges").getJSONObject(0).getString("id"))
        assertEquals("deleted-id", json.getJSONArray("deletedAnnotationIds").getString(0))
    }

    @Test fun preIdentitySerializerRemainsCompatibleWithOldManifestFingerprints() {
        val workspace = MeetingWorkspace(
            transcriptHighlights = listOf(TranscriptHighlight(1, 6, "#3988E8", "new-id")),
            deletedAnnotationIds = setOf("deleted-id")
        )
        val oldPayload = workspaceToPreIdentityJson(workspace)
        assertFalse(oldPayload.getJSONArray("transcriptHighlights").getJSONObject(0).has("id"))
        assertFalse(oldPayload.has("deletedAnnotationIds"))
        assertTrue(workspaceToJson(workspace).getJSONArray("transcriptHighlights").getJSONObject(0).has("id"))
    }
}
