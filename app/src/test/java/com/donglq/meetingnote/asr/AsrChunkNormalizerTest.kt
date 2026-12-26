package com.donglq.meetingnote.asr

import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AsrChunkNormalizerTest {
    @Test
    fun normalizesZonePhraseSplitAcrossTwoTenSecondChunks() {
        val result = AsrChunkNormalizer.normalize(
            listOf(
                TranscriptSegment(0L, 10_000L, "NHỊP TIM Ở JOHN", rawText = "NHỊP TIM Ở JOHN"),
                TranscriptSegment(10_000L, 20_000L, "HAI TỨC LÀ", rawText = "HAI TỨC LÀ")
            )
        )

        assertEquals(1, result.size)
        assertEquals("Nhịp tim Zone 2: tức là", result.single().text)
        assertEquals(0L, result.single().startMs)
        assertEquals(20_000L, result.single().endMs)
        assertEquals("NHỊP TIM Ở JOHN HAI TỨC LÀ", result.single().rawText)
    }

    @Test
    fun normalizesFullDateSplitAtTenSecondBoundary() {
        val result = AsrChunkNormalizer.normalize(
            listOf(
                TranscriptSegment(
                    0L, 10_000L,
                    "BÂY GIỜ LÀ MƯỜI SÁU GIỜ MƯỜI SÁU PHÚT NGÀY HAI MƯƠI MỐT",
                    rawText = "BÂY GIỜ LÀ MƯỜI SÁU GIỜ MƯỜI SÁU PHÚT NGÀY HAI MƯƠI MỐT"
                ),
                TranscriptSegment(
                    10_000L, 20_000L,
                    "THÁNG MƯỜI HAI NĂM HAI KHÔNG HAI SÁU MÌNH BẮT ĐẦU",
                    rawText = "THÁNG MƯỜI HAI NĂM HAI KHÔNG HAI SÁU MÌNH BẮT ĐẦU"
                )
            )
        )

        assertEquals(1, result.size)
        assertEquals("Bây giờ là 16:16 ngày 21/12/2026 mình bắt đầu", result.single().text)
        assertEquals(0L, result.single().startMs)
        assertEquals(20_000L, result.single().endMs)
    }

    @Test
    fun leavesChunksSeparateWhenNoCrossBoundaryNormalizationIsNeeded() {
        val result = AsrChunkNormalizer.normalize(
            listOf(
                TranscriptSegment(0L, 10_000L, "HÔM NAY HỌP", rawText = "HÔM NAY HỌP"),
                TranscriptSegment(10_000L, 20_000L, "VỀ TIẾN ĐỘ", rawText = "VỀ TIẾN ĐỘ")
            )
        )

        assertEquals(2, result.size)
        assertEquals("Hôm nay họp", result[0].text)
        assertEquals("Về tiến độ", result[1].text)
        assertNotEquals(result[0].rawText, result[1].rawText)
    }

    @Test
    fun normalizesPhraseSplitAcrossThreeChunks() {
        val result = AsrChunkNormalizer.normalize(
            listOf(
                TranscriptSegment(0L, 10_000L, "NHỊP TIM", rawText = "NHỊP TIM"),
                TranscriptSegment(10_000L, 20_000L, "Ở JOHN", rawText = "Ở JOHN"),
                TranscriptSegment(20_000L, 30_000L, "HAI TỨC LÀ", rawText = "HAI TỨC LÀ")
            )
        )

        assertEquals(1, result.size)
        assertEquals("Nhịp tim Zone 2: tức là", result.single().text)
        assertEquals(30_000L, result.single().endMs)
    }
}
