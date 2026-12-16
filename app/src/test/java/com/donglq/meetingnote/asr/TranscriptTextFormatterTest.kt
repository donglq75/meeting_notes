package com.donglq.meetingnote.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptTextFormatterTest {
    @Test
    fun convertsAllUppercaseVietnameseToSentenceCase() {
        assertEquals(
            "Danh sách còn xem xét như thế nào thì nó phải tùy vào từng cây sady.",
            TranscriptTextFormatter.format(
                "DANH SÁCH CÒN XEM XÉT NHƯ THẾ NÀO THÌ NÓ PHẢI TÙY VÀO TỪNG CÂY SADY."
            )
        )
    }

    @Test
    fun preservesKnownAcronyms() {
        assertEquals(
            "Bộ phận MEP phối hợp với BIM và QLDA.",
            TranscriptTextFormatter.format("BỘ PHẬN MEP PHỐI HỢP VỚI BIM VÀ QLDA.")
        )
    }

    @Test
    fun leavesMixedCaseUserEditsUntouched() {
        val edited = "Tên dự án ABC đã được kiểm tra."
        assertEquals(edited, TranscriptTextFormatter.format(edited))
    }

    @Test
    fun capitalizesAfterSentencePunctuation() {
        assertEquals(
            "Đã rõ. Các anh chị tiếp tục nhé!",
            TranscriptTextFormatter.format("ĐÃ RÕ. CÁC ANH CHỊ TIẾP TỤC NHÉ!")
        )
    }
}
