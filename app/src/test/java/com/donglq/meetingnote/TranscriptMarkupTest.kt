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

    @Test fun adjacentSameColorHighlightsMergeIntoANewIdentity() {
        val existing = listOf(TranscriptHighlight(0, 4, "#3988E8", "left-id"))
        val merged = mergeAdjacentMarkupRanges(existing, TranscriptHighlight(4, 8, "#3988E8", "right-id"))
        assertEquals(1, merged.size)
        assertEquals(TranscriptHighlight(0, 8, "#3988E8", "right-id"), merged.single())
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
            TranscriptHighlight(0, 3, "__STRIKE__", "stroke-id"),
            TranscriptHighlight(0, 6, "#3988E8", "highlight-id")
        )
        assertEquals(
            listOf(
                TranscriptHighlight(0, 6, "#3988E8", "highlight-id"),
                TranscriptHighlight(0, 7, "__STRIKE__", "new-stroke-id")
            ),
            mergeAdjacentMarkupRanges(existing, TranscriptHighlight(3, 7, "__STRIKE__", "new-stroke-id"))
        )
    }

    @Test fun highlightsAcrossNewlineMergeIntoOneRange() {
        val text = "ý kiến đầu\ný kiến sau"
        val existing = listOf(TranscriptHighlight(0, 10, "#3988E8", "original-id"))
        assertEquals(
            listOf(TranscriptHighlight(0, text.length, "#3988E8", "incoming-id")),
            mergeAdjacentMarkupRanges(existing, TranscriptHighlight(11, text.length, "#3988E8", "incoming-id"), text)
        )
    }

    @Test fun erasingStrokeCreatesFreshIdsForBothSurvivingFragments() {
        val existing = listOf(TranscriptHighlight(0, 10, "#3988E8", "original-id"))
        val fragments = eraseMarkupRange(existing, 3, 7)
        assertEquals(listOf(0 to 3, 7 to 10), fragments.map { it.start to it.end })
        org.junit.Assert.assertNotEquals("original-id", fragments.first().id)
        org.junit.Assert.assertNotEquals("original-id", fragments.last().id)
        org.junit.Assert.assertNotEquals(fragments.first().id, fragments.last().id)
    }

    @Test fun erasingStrokePreservesUntouchedItemsAndCreatesDeterministicFragments() {
        val left = TranscriptHighlight(0, 3, "#3988E8", "left-original")
        val crossed = TranscriptHighlight(2, 9, "__STRIKE__", "crossed")
        val untouched = TranscriptHighlight(12, 16, "#55B86A", "untouched")
        var next = 0
        val result = eraseMarkupRange(listOf(left, crossed, untouched), 4, 7) { "fragment-${++next}" }
        assertEquals(listOf(0 to 3, 2 to 4, 7 to 9, 12 to 16), result.map { it.start to it.end })
        assertEquals(listOf("left-original", "fragment-1", "fragment-2", "untouched"), result.map { it.id })
    }

    @Test fun emptyOrReversedEraseRangeDoesNotMutateExistingMarkup() {
        val existing = listOf(TranscriptHighlight(2, 8, "#3988E8", "stable"))
        assertEquals(existing, eraseMarkupRange(existing, 5, 5))
        assertEquals(existing, eraseMarkupRange(existing, 8, 2))
    }

    @Test fun erasingStrokeRemovesFullyCoveredPencilAndHighlight() {
        val existing = listOf(
            TranscriptHighlight(0, 5, "#3988E8"),
            TranscriptHighlight(2, 8, "__STRIKE__")
        )
        assertEquals(emptyList<TranscriptHighlight>(), eraseMarkupRange(existing, 0, 10))
    }

    @Test fun reanchorsHighlightAfterTranscriptPrefixIsInserted() {
        val oldText = "Mình sẽ chạy bộ sáng mai."
        val newText = "Hôm nay, mình sẽ chạy bộ sáng mai."
        val range = reanchorTranscriptRange(oldText, newText, 8, 15)
        assertEquals("chạy bộ", newText.substring(range!!.first, range.last + 1))
        assertEquals(17, range.first)
    }

    @Test fun repeatedQuoteUsesSurroundingContextToChooseCorrectOccurrence() {
        val oldText = "Quyết định A. Giữ nguyên ngân sách. Sau đó chuyển sang mục B."
        val newText = "Ghi chú cũ. Quyết định A. Giữ nguyên ngân sách. Sau đó chuyển sang mục B. Nhắc lại: Giữ nguyên ngân sách."
        val start = oldText.indexOf("Giữ nguyên ngân sách")
        val end = start + "Giữ nguyên ngân sách".length
        val range = reanchorTranscriptRange(oldText, newText, start, end)
        assertEquals(newText.indexOf("Giữ nguyên ngân sách"), range!!.first)
    }

    @Test fun unmatchedRangeIsNotAttachedToAnUnrelatedSentence() {
        val range = reanchorTranscriptRange("Cần giữ nguyên ngân sách.", "Cần xem lại tiến độ.", 4, 24)
        assertNull(range)
    }

    @Test fun reanchoringPreservesAnnotationIdentity() {
        val item = TranscriptHighlight(4, 11, "#3988E8", "stable-id")
        val moved = reanchorTranscriptHighlights("abc một hai xyz", "phần mở đầu abc một hai xyz", listOf(item)).single()
        assertEquals("stable-id", moved.id)
        assertEquals("một hai", "phần mở đầu abc một hai xyz".substring(moved.start, moved.end))
    }
}
