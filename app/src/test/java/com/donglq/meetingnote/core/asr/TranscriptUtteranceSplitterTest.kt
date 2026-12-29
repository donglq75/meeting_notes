package com.donglq.meetingnote.core.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranscriptUtteranceSplitterTest {
    @Test
    fun splitsTextAndAllowsDifferentOrUnknownSpeakersWhilePreservingOverlappingAudioWindow() {
        val source = TranscriptSegment(
            startMs = 1_200L,
            endMs = 5_800L,
            text = "Xin chào. Tôi xin bổ sung.",
            speakerId = "speaker-0",
            rawText = "xin chao toi xin bo sung",
            speakerEmbedding = listOf(0.1f, 0.2f)
        )

        val result = splitTranscriptSegmentIntoUtterances(
            source,
            listOf("Xin chào.", "Tôi xin bổ sung.", "Đúng rồi."),
            listOf("speaker-0", "speaker-1", null)
        )

        assertEquals(listOf("Xin chào.", "Tôi xin bổ sung.", "Đúng rồi."), result.map { it.text })
        assertEquals(listOf("speaker-0", "speaker-1", null), result.map { it.speakerId })
        assertEquals(listOf(1_200L, 1_200L, 1_200L), result.map { it.startMs })
        assertEquals(listOf(5_800L, 5_800L, 5_800L), result.map { it.endMs })
        assertNull(result.first().rawText)
        assertNull(result.first().speakerEmbedding)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSingleUtterance() {
        splitTranscriptSegmentIntoUtterances(
            TranscriptSegment(0, 1_000, "Only one"),
            listOf("Only one"),
            listOf("speaker-0")
        )
    }
}
