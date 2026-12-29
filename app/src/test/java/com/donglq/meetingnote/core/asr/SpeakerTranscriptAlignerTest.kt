package com.donglq.meetingnote.core.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerTranscriptAlignerTest {
    @Test
    fun assignsSpeakerWhenOneTurnClearlyCoversSegment() {
        val segment = TranscriptSegment(1_000, 3_000, "Xin chào")
        val turns = listOf(SpeakerTurn(900, 3_100, "speaker-0", 0.9f))

        assertEquals("speaker-0", SpeakerTranscriptAligner.align(listOf(segment), turns).single().speakerId)
    }

    @Test
    fun leavesMixedSpeakerChunkUnassigned() {
        val segment = TranscriptSegment(0, 10_000, "Nội dung có nhiều người nói")
        val turns = listOf(
            SpeakerTurn(0, 5_000, "speaker-0"),
            SpeakerTurn(5_000, 10_000, "speaker-1")
        )

        assertEquals(null, SpeakerTranscriptAligner.align(listOf(segment), turns).single().speakerId)
    }

    @Test
    fun ignoresLowConfidenceTurns() {
        val segment = TranscriptSegment(0, 2_000, "Nội dung")
        val turns = listOf(SpeakerTurn(0, 2_000, "speaker-0", 0.2f))

        assertEquals(null, SpeakerTranscriptAligner.align(listOf(segment), turns).single().speakerId)
    }

    @Test
    fun preservesExistingTranscriptWhenNoTurnMatches() {
        val segment = TranscriptSegment(0, 2_000, "Nội dung", speakerId = "speaker-manual")

        assertEquals(
            "speaker-manual",
            SpeakerTranscriptAligner.align(listOf(segment), emptyList()).single().speakerId
        )
    }
    @Test
    fun reportsInsufficientCoverageForUnlabelledSegment() {
        val segment = TranscriptSegment(0, 10_000, "Một câu dài")
        val result = SpeakerTranscriptAligner.alignWithDiagnostics(
            listOf(segment),
            listOf(SpeakerTurn(0, 2_000, "speaker-0"))
        )
        assertEquals(null, result.segments.single().speakerId)
        assertEquals("insufficient_coverage", result.diagnostics.single().reason)
        assertEquals(20, result.diagnostics.single().coveragePercent)
    }

    @Test
    fun reportsAmbiguousOverlapInsteadOfGuessing() {
        val segment = TranscriptSegment(0, 10_000, "Hai người nói")
        val result = SpeakerTranscriptAligner.alignWithDiagnostics(
            listOf(segment),
            listOf(
                SpeakerTurn(0, 6_000, "speaker-0"),
                SpeakerTurn(4_000, 10_000, "speaker-1")
            )
        )
        assertEquals(null, result.segments.single().speakerId)
        assertEquals("ambiguous_speaker_overlap", result.diagnostics.single().reason)
        assertEquals(60, result.diagnostics.single().coveragePercent)
    }

    @Test
    fun reportsNoOverlap() {
        val segment = TranscriptSegment(5_000, 7_000, "Không có lượt nói")
        val result = SpeakerTranscriptAligner.alignWithDiagnostics(
            listOf(segment),
            listOf(SpeakerTurn(0, 2_000, "speaker-0"))
        )
        assertEquals("no_overlap", result.diagnostics.single().reason)
    }

}
    @Test
    fun groupsAdjacentChunksFromSameSpeakerIntoOneRun() {
        val segments = listOf(
            TranscriptSegment(0, 1_000, "Xin chào", speakerId = "speaker-0"),
            TranscriptSegment(1_000, 2_000, "mọi người", speakerId = "speaker-0"),
            TranscriptSegment(2_000, 3_000, "Con chào bố", speakerId = "speaker-1"),
            TranscriptSegment(3_000, 4_000, "Con khỏe không?", speakerId = "speaker-1")
        )
        assertEquals(
            listOf(SpeakerTranscriptRun(0, 2, "speaker-0"), SpeakerTranscriptRun(2, 4, "speaker-1")),
            groupConsecutiveSpeakerSegments(segments)
        )
    }

    @Test
    fun groupsAdjacentUnknownSegmentsWithoutJoiningAcrossKnownSpeaker() {
        val segments = listOf(
            TranscriptSegment(0, 1_000, "Bố nói", speakerId = "speaker-0"),
            TranscriptSegment(1_000, 2_000, "Câu chưa rõ"),
            TranscriptSegment(2_000, 3_000, "Câu tiếp chưa rõ"),
            TranscriptSegment(3_000, 4_000, "Con nói", speakerId = "speaker-1")
        )
        assertEquals(
            listOf(
                SpeakerTranscriptRun(0, 1, "speaker-0"),
                SpeakerTranscriptRun(1, 3, null),
                SpeakerTranscriptRun(3, 4, "speaker-1")
            ),
            groupConsecutiveSpeakerSegments(segments)
        )
    }
}
