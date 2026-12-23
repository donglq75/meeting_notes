package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranscriptMarkupTest {
    @Test fun selectionSnapsToWholeVietnameseWord() {
        assertEquals(4..7, snapTranscriptSelectionToWords("Tôi đang họp", 5, 6))
    }

    @Test fun selectionIncludesCombiningMarksWithoutSplittingWord() {
        assertEquals(0..3, snapTranscriptSelectionToWords("a\u0301bc", 1, 2))
    }

    @Test fun collapsedSelectionDoesNotCreateMarkup() {
        assertNull(snapTranscriptSelectionToWords("xin chào", 2, 2))
    }

    @Test fun adjacentSameColorHighlightsMerge() {
        val existing = listOf(TranscriptHighlight(0, 4, "#3988E8"))
        assertEquals(
            listOf(TranscriptHighlight(0, 8, "#3988E8")),
            mergeAdjacentMarkupRanges(existing, TranscriptHighlight(4, 8, "#3988E8"))
        )
    }

    @Test fun overlappingDifferentColorHighlightsRemainSeparate() {
        val existing = listOf(TranscriptHighlight(0, 6, "#3988E8"))
        assertEquals(
            listOf(
                TranscriptHighlight(0, 6, "#3988E8"),
                TranscriptHighlight(4, 9, "#55B86A")
            ),
            mergeAdjacentMarkupRanges(existing, TranscriptHighlight(4, 9, "#55B86A"))
        )
    }

    @Test fun adjacentPencilRangesMergeWithoutTouchingHighlights() {
        val existing = listOf(
            TranscriptHighlight(0, 3, "__STRIKE__"),
            TranscriptHighlight(0, 6, "#3988E8")
        )
        assertEquals(
            listOf(
                TranscriptHighlight(0, 6, "#3988E8"),
                TranscriptHighlight(0, 7, "__STRIKE__")
            ),
            mergeAdjacentMarkupRanges(existing, TranscriptHighlight(3, 7, "__STRIKE__"))
        )
    }
}
