package com.donglq.meetingnote.sync

import com.donglq.meetingnote.MeetingWorkspace
import com.donglq.meetingnote.SegmentAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WorkspaceFingerprintSerializationTest {
    @Test
    fun segmentAnnotationMapOrderDoesNotChangeSerializedWorkspace() {
        val first = linkedMapOf(
            "segment-b" to SegmentAnnotation(note = "B", category = "topic", highlighted = true, hashtags = "#b"),
            "segment-a" to SegmentAnnotation(note = "A", category = "decision", highlighted = false, hashtags = "#a")
        )
        val reversed = linkedMapOf(
            "segment-a" to SegmentAnnotation(note = "A", category = "decision", highlighted = false, hashtags = "#a"),
            "segment-b" to SegmentAnnotation(note = "B", category = "topic", highlighted = true, hashtags = "#b")
        )

        assertEquals(
            workspaceToJson(MeetingWorkspace(title = "Meeting", segmentAnnotations = first)).toString(),
            workspaceToJson(MeetingWorkspace(title = "Meeting", segmentAnnotations = reversed)).toString()
        )
    }

    @Test
    fun actualAnnotationChangeStillChangesSerializedWorkspace() {
        val original = MeetingWorkspace(
            title = "Meeting",
            segmentAnnotations = mapOf(
                "segment-a" to SegmentAnnotation(note = "Decision A", category = "decision")
            )
        )
        val changed = MeetingWorkspace(
            title = "Meeting",
            segmentAnnotations = mapOf(
                "segment-a" to SegmentAnnotation(note = "Decision B", category = "decision")
            )
        )

        assertNotEquals(workspaceToJson(original).toString(), workspaceToJson(changed).toString())
    }
}
