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
    fun normalizesPercentMoneyDatesAndTimeWhenContextIsClear() {
        assertEquals("Tăng 15% nhé.", TranscriptTextFormatter.format("TĂNG MƯỜI LĂM PHẦN TRĂM NHÉ."))
        assertEquals("Tổng giá trị là 2.500.000.000 đồng.", TranscriptTextFormatter.format("TỔNG GIÁ TRỊ LÀ HAI TỶ NĂM TRĂM TRIỆU ĐỒNG."))
        assertEquals("Ngày 16/01/2027 họp.", TranscriptTextFormatter.format("NGÀY MƯỜI SÁU THÁNG MỘT NĂM HAI NGHÌN KHÔNG TRĂM HAI MƯƠI BẢY HỌP."))
        assertEquals("Ngày 16/01/2027 họp.", TranscriptTextFormatter.format("Ngày mười sáu tháng một năm hai nghìn không trăm hai mươi bảy họp."))
        assertEquals("Ngày 20/12/2026 họp.", TranscriptTextFormatter.format("Ngày hai mươi tháng mười hai năm hai nghìn không trăm hai mươi sáu họp."))
        assertEquals("Ngày 20/12/2026 họp.", TranscriptTextFormatter.format("Ngày hai mươi tháng mười hai năm hai không hai sáu họp."))
        assertEquals("Ngày 21/12/2026 họp.", TranscriptTextFormatter.format("Ngày hai mươi mốt tháng mười hai năm hai không hai sáu họp."))
        assertEquals("Hôm qua là ngày 26/12/2026.", TranscriptTextFormatter.format("Hôm qua là ngày hai mươi sáu tháng mười hai năm hai không hai sáu."))
        assertEquals("Hôm qua là ngày 27/12/2026.", TranscriptTextFormatter.format("Hôm qua là ngày hai mươi bảy tháng mười hai năm hai không hai sáu."))
        assertEquals("Ngày 20/12/2026 họp.", TranscriptTextFormatter.format("NGÀY HAI MƯƠI THÁNG MƯỜI HAI NĂM HAI KHÔNG HAI SÁU HỌP."))
        assertEquals("ngày 16/01/2027 họp.", TranscriptTextFormatter.format("ngày mười sáu tháng một năm hai nghìn không trăm hai mươi bảy họp."))
        assertEquals("Bắt đầu lúc 14:30.", TranscriptTextFormatter.format("BẮT ĐẦU LÚC MƯỜI BỐN GIỜ BA MƯƠI PHÚT."))
    }

    @Test
    fun normalizesHeartRateRangesAndSpokenBpm() {
        assertEquals(
            "Hôm nay ngày 20/12/2026 mình đi chạy long run 11 km. Nhịp tim Zone 2: 129–145 bpm.",
            TranscriptTextFormatter.format(
                "HÔM NAY NGÀY HAI MƯƠI THÁNG MƯỜI HAI NĂM HAI KHÔNG HAI SÁU MÌNH ĐI CHẠY LONG RUN MƯỜI MỘT KM. NHỊP TIM JOHN HAI MỘT TRĂM HAI MƯƠI CHÍN ĐẾN MỘT TRĂM BỐN MƯƠI LĂM BIT PERMINIT BPM."
            )
        )
    }

    @Test
    fun correctsKnownRunningTermsOnlyInTheirSpecificPhrases() {
        assertEquals(
            "Hôm qua mình chạy long run tại Time City. Nhịp tim Zone 2: tức là.",
            TranscriptTextFormatter.format(
                "HÔM QUA MÌNH CHẠY LONG RĂN TẠI TIME CD. NHỊP TIM Ở JOHN HAI TỨC LÀ."
            )
        )
    }

    @Test
    fun parsesVietnameseHundredsAndTensCorrectly() {
        assertEquals("129 km.", TranscriptTextFormatter.format("MỘT TRĂM HAI MƯƠI CHÍN KM."))
        assertEquals("145 bpm.", TranscriptTextFormatter.format("MỘT TRĂM BỐN MƯƠI LĂM BPM."))
        assertEquals("129–145 bpm.", TranscriptTextFormatter.format("MỘT TRĂM HAI CHÍN ĐẾN MỘT TRĂM BỐN MƯƠI LĂM BPM."))
        assertEquals("2.026 đồng.", TranscriptTextFormatter.format("HAI NGHÌN KHÔNG TRĂM HAI MƯƠI SÁU ĐỒNG."))
    }

    @Test
    fun keepsAmbiguousNumberWordsAndInvalidDatesAsWords() {
        assertEquals("Một số vấn đề cần xem lại.", TranscriptTextFormatter.format("MỘT SỐ VẤN ĐỀ CẦN XEM LẠI."))
        assertEquals("Ngày ba mươi hai tháng một.", TranscriptTextFormatter.format("NGÀY BA MƯƠI HAI THÁNG MỘT."))
    }

    @Test
    fun normalizesSpokenDecimalKilometers() {
        assertEquals(
            "Quãng đường 11,25 km.",
            TranscriptTextFormatter.format("Quãng đường mười một phẩy hai lăm ki lô mét.")
        )
        assertEquals(
            "Quãng đường 11,25 km.",
            TranscriptTextFormatter.format("QUÃNG ĐƯỜNG MƯỜI MỘT PHẨY HAI LĂM KI LÔ MÉT.")
        )
        assertEquals(
            "Quãng đường 11,25 km.",
            TranscriptTextFormatter.format("Quãng đường mười một phẩy hai mươi lăm ki lô mét.")
        )
        assertEquals(
            "Quãng đường 11,25 km.",
            TranscriptTextFormatter.format("QUÃNG ĐƯỜNG MƯỜI MỘT PHẨY HAI MƯƠI LĂM KI LÔ MÉT.")
        )
    }

    @Test
    fun normalizesDecimalAndAreaOnlyWithExplicitUnits() {
        assertEquals("Diện tích 35 m².", TranscriptTextFormatter.format("DIỆN TÍCH BA MƯƠI LĂM MÉT VUÔNG."))
        assertEquals("Tỷ lệ 3,5%.", TranscriptTextFormatter.format("TỶ LỆ BA PHẨY NĂM PHẦN TRĂM."))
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
