package com.donglq.meetingnote.sync

import com.donglq.meetingnote.MeetingWorkspace
import com.donglq.meetingnote.PersonalReviewNote
import com.donglq.meetingnote.SegmentAnnotation
import com.donglq.meetingnote.TimedMeetingNote
import com.donglq.meetingnote.TranscriptHighlight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceMergeEngineTest {
    @Test
    fun primaryScalarValuesWinAndTextCollectionsAreUnionedDeterministically() {
        val merged = WorkspaceMergeEngine.merge(
            MeetingWorkspace(title = "Primary", notes = "  first  ", keywords = "alpha beta"),
            MeetingWorkspace(title = "Secondary", notes = "first\nsecond", keywords = "beta gamma")
        )

        assertEquals("Primary", merged.title)
        assertEquals("first\nsecond", merged.notes)
        assertEquals("alpha, beta, gamma", merged.keywords)
    }

    @Test
    fun blankPrimaryTitleFallsBackToSecondary() {
        assertEquals(
            "Secondary",
            WorkspaceMergeEngine.merge(
                MeetingWorkspace(title = " "),
                MeetingWorkspace(title = "Secondary")
            ).title
        )
    }

    @Test
    fun primaryItemsWinDuplicateIdsAndDeletedIdsSuppressItemsFromBothSides() {
        val merged = WorkspaceMergeEngine.merge(
            MeetingWorkspace(
                timedNotes = listOf(TimedMeetingNote(10, "primary", "same"), TimedMeetingNote(20, "delete", "gone")),
                personalReviewNotes = listOf(PersonalReviewNote("q", "t", "primary", id = "review")),
                transcriptHighlights = listOf(TranscriptHighlight(1, 2, "#00ff00", "mark")),
                deletedAnnotationIds = setOf("gone", "deleted-mark")
            ),
            MeetingWorkspace(
                timedNotes = listOf(TimedMeetingNote(99, "secondary", "same"), TimedMeetingNote(30, "delete", "gone")),
                personalReviewNotes = listOf(PersonalReviewNote("q2", "t", "secondary", id = "review")),
                transcriptHighlights = listOf(TranscriptHighlight(3, 4, "#ff0000", "deleted-mark"))
            )
        )

        assertEquals(listOf(TimedMeetingNote(10, "primary", "same")), merged.timedNotes)
        assertEquals("primary", merged.personalReviewNotes.single().note)
        assertEquals(listOf(TranscriptHighlight(1, 2, "#00ff00", "mark")), merged.transcriptHighlights)
        assertTrue(merged.deletedAnnotationIds.containsAll(setOf("gone", "deleted-mark")))
    }

    @Test
    fun segmentAnnotationsMergeFieldsAndKeepPrimaryIdentity() {
        val merged = WorkspaceMergeEngine.merge(
            MeetingWorkspace(segmentAnnotations = mapOf(
                "line-1" to SegmentAnnotation("primary note", "decision", true, "#a #b", "primary-id")
            )),
            MeetingWorkspace(segmentAnnotations = mapOf(
                "line-1" to SegmentAnnotation("secondary note", "question", false, "#b #c", "secondary-id"),
                "line-2" to SegmentAnnotation("extra", "topic", false, "#d", "extra-id")
            ))
        )

        val combined = merged.segmentAnnotations.getValue("line-1")
        assertEquals("primary note\nsecondary note", combined.note)
        assertEquals("decision", combined.category)
        assertTrue(combined.highlighted)
        assertEquals("#a #b #c", combined.hashtags)
        assertEquals("primary-id", combined.id)
        assertEquals("extra-id", merged.segmentAnnotations.getValue("line-2").id)
    }

    @Test
    fun deletedSegmentAnnotationIsNotResurrected() {
        val merged = WorkspaceMergeEngine.merge(
            MeetingWorkspace(
                segmentAnnotations = mapOf("line" to SegmentAnnotation(note = "deleted", id = "annotation")),
                deletedAnnotationIds = setOf("annotation")
            ),
            MeetingWorkspace(segmentAnnotations = mapOf("line" to SegmentAnnotation(note = "stale", id = "annotation")))
        )
        assertTrue(merged.segmentAnnotations.isEmpty())
        assertTrue(merged.deletedAnnotationIds.contains("annotation"))
    }
}
