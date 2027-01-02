package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportantContentLinkingTest {
    @Test
    fun findsMatchingOccurrenceAndPreservesOrder() {
        val text = "Kế hoạch\nKế hoạch"
        val first = TranscriptHighlight(0, 8, "#3988E8", "first")
        val second = TranscriptHighlight(9, text.length, "#3988E8", "second")

        assertEquals(first, findImportantContentHighlight(listOf(first, second), text, "Kế hoạch", 0, false))
        assertEquals(second, findImportantContentHighlight(listOf(first, second), text, "Kế hoạch", 1, false))
    }

    @Test
    fun normalizedModeCollapsesWhitespaceOnlyWhenRequested() {
        val text = "Tiến độ\ncuộc họp"
        val highlight = TranscriptHighlight(0, text.length, "#3988E8", "h1")

        assertEquals(highlight, findImportantContentHighlight(listOf(highlight), text, "Tiến độ cuộc họp", 0, true))
        assertNull(findImportantContentHighlight(listOf(highlight), text, "Tiến độ cuộc họp", 0, false))
    }

    @Test
    fun ignoresStrikeAndOutOfBoundsAnnotations() {
        val text = "Nội dung"
        val strike = TranscriptHighlight(0, text.length, "__STRIKE__", "strike")
        val invalid = TranscriptHighlight(-1, text.length, "#3988E8", "invalid")

        assertNull(findImportantContentHighlight(listOf(strike, invalid), text, "Nội dung", 0, false))
    }

    @Test
    fun ignoresReversedAnnotationRange() {
        val reversed = TranscriptHighlight(5, 2, "#3988E8", "reversed")
        assertNull(findImportantContentHighlight(listOf(reversed), "Nội dung", "dung", 0, false))
    }

    @Test
    fun negativeOccurrenceReturnsNull() {
        val highlight = TranscriptHighlight(0, 4, "#3988E8", "h1")
        assertNull(findImportantContentHighlight(listOf(highlight), "Ghi chú", "Ghi", -1, false))
    }
}
