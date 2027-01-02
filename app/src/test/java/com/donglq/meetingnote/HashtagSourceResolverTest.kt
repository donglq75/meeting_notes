package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HashtagSourceResolverTest {
    @Test
    fun generatedHashtagResolvesItsImportantContentAndTranscriptRange() {
        val transcript = "Báo cáo Tiến độ"
        val highlight = TranscriptHighlight(8, transcript.length, "#3988E8", "h1")

        val result = resolveHashtagSourceMatch(
            tag = "#Tiến_độ",
            meetingNotes = "Chi phí vận hành\nTiến độ",
            transcriptText = transcript,
            transcriptHighlights = listOf(highlight)
        )

        assertEquals("Tiến độ", result?.item)
        assertEquals(highlight, result?.highlight)
    }

    @Test
    fun partialKeywordMatchResolvesImportantContentWithoutSourceRange() {
        val result = resolveHashtagSourceMatch(
            tag = "#Chi_phí",
            meetingNotes = "Chi phí tăng trong quý này",
            transcriptText = "Không có đoạn highlight tương ứng",
            transcriptHighlights = emptyList()
        )

        assertEquals("Chi phí tăng trong quý này", result?.item)
        assertNull(result?.highlight)
    }

    @Test
    fun unmatchedHashtagReturnsNull() {
        assertNull(
            resolveHashtagSourceMatch(
                tag = "#Khác",
                meetingNotes = "Tiến độ",
                transcriptText = "Tiến độ",
                transcriptHighlights = emptyList()
            )
        )
    }

    @Test
    fun invalidHighlightRangeIsIgnored() {
        val transcript = "Tiến độ"
        val invalid = TranscriptHighlight(-1, transcript.length, "#3988E8", "bad")

        val result = resolveHashtagSourceMatch(
            tag = "#Tiến_độ",
            meetingNotes = "Tiến độ",
            transcriptText = transcript,
            transcriptHighlights = listOf(invalid)
        )

        assertEquals("Tiến độ", result?.item)
        assertNull(result?.highlight)
    }
}
