package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportantContentProjectionTest {
    @Test
    fun projectsValidHighlightsInTranscriptOrder() {
        val text = "Mở đầu\nKế hoạch   tháng này\nKết luận"
        val highlights = listOf(
            TranscriptHighlight(28, text.length, "#3988E8", "last"),
            TranscriptHighlight(7, 27, "#55B86A", "middle"),
            TranscriptHighlight(0, 6, "#E8C547", "first")
        )

        assertEquals(
            "Mở đầu\nKế hoạch tháng này\nKết luận",
            buildImportantContentFromHighlights(highlights, text)
        )
    }

    @Test
    fun excludesStrikeBlankAndInvalidRanges() {
        val text = "Một đoạn\nHai đoạn"
        val highlights = listOf(
            TranscriptHighlight(0, 8, "__STRIKE__", "strike"),
            TranscriptHighlight(0, 8, "#3988E8", "valid"),
            TranscriptHighlight(8, 9, "#3988E8", "whitespace"),
            TranscriptHighlight(-1, 3, "#3988E8", "negative"),
            TranscriptHighlight(0, text.length + 1, "#3988E8", "past-end"),
            TranscriptHighlight(7, 3, "#3988E8", "reversed"),
            TranscriptHighlight(0, 0, "#3988E8", "empty")
        )

        assertEquals("Một đoạn", buildImportantContentFromHighlights(highlights, text))
    }

    @Test
    fun preservesRepeatedQuotesAsSeparateNdqtEntries() {
        val text = "Ưu tiên\nƯu tiên"
        val highlights = listOf(
            TranscriptHighlight(0, 7, "#3988E8", "one"),
            TranscriptHighlight(8, text.length, "#55B86A", "two")
        )

        assertEquals("Ưu tiên\nƯu tiên", buildImportantContentFromHighlights(highlights, text))
    }

    @Test
    fun returnsEmptyWhenNoSurvivingHighlightExists() {
        assertEquals("", buildImportantContentFromHighlights(emptyList(), "Nội dung"))
    }
}
