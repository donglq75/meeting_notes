package com.donglq.meetingnote.sync

import com.donglq.meetingnote.SegmentAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WorkspaceFingerprintSerializationTest {
    @Test
    fun segmentAnnotationMapOrderDoesNotChangeCanonicalOrder() {
        val first = linkedMapOf(
            "segment-b" to SegmentAnnotation(note = "B", category = "topic", highlighted = true, hashtags = "#b"),
            "segment-a" to SegmentAnnotation(note = "A", category = "decision", highlighted = false, hashtags = "#a")
        )
        val reversed = linkedMapOf(
            "segment-a" to SegmentAnnotation(note = "A", category = "decision", highlighted = false, hashtags = "#a"),
            "segment-b" to SegmentAnnotation(note = "B", category = "topic", highlighted = true, hashtags = "#b")
        )

        assertEquals(
            sortedSegmentAnnotations(first).toList(),
            sortedSegmentAnnotations(reversed).toList()
        )
        assertEquals(listOf("segment-a", "segment-b"), sortedSegmentAnnotations(first).keys.toList())
    }

    @Test
    fun actualAnnotationChangeRemainsVisibleInCanonicalData() {
        val original = mapOf(
            "segment-a" to SegmentAnnotation(note = "Decision A", category = "decision")
        )
        val changed = mapOf(
            "segment-a" to SegmentAnnotation(note = "Decision B", category = "decision")
        )

        assertNotEquals(sortedSegmentAnnotations(original), sortedSegmentAnnotations(changed))
    }
}
