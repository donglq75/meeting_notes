package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportantContentHighlightIndexTest {
    @Test
    fun exactAndNormalizedLookupsPreserveAnnotationOrder() {
        val text = "Kế hoạch\nTiến độ  cuộc họp\nKế hoạch"
        val first = TranscriptHighlight(0, 8, "#3988E8", "first")
        val middle = TranscriptHighlight(9, 27, "#3988E8", "middle")
        val second = TranscriptHighlight(28, text.length, "#3988E8", "second")
        val index = ImportantContentHighlightIndex(listOf(first, middle, second), text)

        assertEquals(first, index.find("Kế hoạch", 0, false))
        assertEquals(second, index.find("Kế hoạch", 1, false))
        assertEquals(middle, index.find("Tiến độ cuộc họp", 0, true))
        assertNull(index.find("Tiến độ cuộc họp", 0, false))
    }

    @Test
    fun ignoresStrikeAndInvalidRanges() {
        val text = "Nội dung"
        val strike = TranscriptHighlight(0, text.length, "__STRIKE__", "strike")
        val negative = TranscriptHighlight(-1, 3, "#3988E8", "negative")
        val reversed = TranscriptHighlight(5, 2, "#3988E8", "reversed")
        val outside = TranscriptHighlight(0, text.length + 1, "#3988E8", "outside")
        val valid = TranscriptHighlight(0, text.length, "#3988E8", "valid")
        val index = ImportantContentHighlightIndex(listOf(strike, negative, reversed, outside, valid), text)

        assertEquals(valid, index.find("Nội dung", 0, false))
        assertNull(index.find("Nội dung", 1, false))
    }

    @Test
    fun negativeAndMissingOccurrencesReturnNull() {
        val text = "Ghi chú"
        val valid = TranscriptHighlight(0, text.length, "#3988E8", "valid")
        val index = ImportantContentHighlightIndex(listOf(valid), text)

        assertNull(index.find("Ghi chú", -1, false))
        assertNull(index.find("Không có", 0, false))
        assertNull(index.find("Ghi chú", 1, false))
    }
}
