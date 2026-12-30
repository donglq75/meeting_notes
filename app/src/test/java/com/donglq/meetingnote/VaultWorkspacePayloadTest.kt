package com.donglq.meetingnote

import com.donglq.meetingnote.sync.mergeWorkspacePayload
import com.donglq.meetingnote.sync.recoverSingleRemoteTranscriptWhenLocalEmpty
import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultWorkspacePayloadTest {
    @Test
    fun sparseAutoSyncSnapshotRecoversPersistedTitleAndHighlights() {
        val persisted = MeetingWorkspace(
            title = "Biên bản họp",
            notes = "Các nội dung đã thống nhất",
            transcriptHighlights = listOf(
                TranscriptHighlight(10, 20, "#00aa00", "h1"),
                TranscriptHighlight(40, 55, "#0000ff", "h2")
            )
        )

        val merged = mergeWorkspacePayload(MeetingWorkspace(), persisted)

        assertEquals("Biên bản họp", merged.title)
        assertEquals("Các nội dung đã thống nhất", merged.notes)
        assertEquals(setOf("h1", "h2"), merged.transcriptHighlights.map { it.id }.toSet())
    }

    @Test
    fun suppliedAndPersistedItemsAreUnionedButDeletedItemsStayDeleted() {
        val supplied = MeetingWorkspace(
            title = "Tiêu đề mới",
            transcriptHighlights = listOf(TranscriptHighlight(10, 20, "#00aa00", "kept")),
            deletedAnnotationIds = setOf("deleted")
        )
        val persisted = MeetingWorkspace(
            title = "Tiêu đề cũ",
            transcriptHighlights = listOf(
                TranscriptHighlight(30, 40, "#0000ff", "other"),
                TranscriptHighlight(50, 60, "#ff0000", "deleted")
            )
        )

        val merged = mergeWorkspacePayload(supplied, persisted)

        assertEquals("Tiêu đề mới", merged.title)
        assertEquals(setOf("kept", "other"), merged.transcriptHighlights.map { it.id }.toSet())
        assertTrue("deleted" in merged.deletedAnnotationIds)
    }
    @Test
    fun emptyLocalTranscriptRecoversOneDistinctAuthenticatedRemoteTranscript() {
        val remote = listOf(
            TranscriptSegment(0L, 1_000L, "Xin chào", "speaker-0"),
            TranscriptSegment(1_000L, 2_000L, "Bắt đầu cuộc họp", "speaker-1")
        )

        assertEquals(
            remote,
            recoverSingleRemoteTranscriptWhenLocalEmpty(emptyList(), listOf(emptyList(), remote, remote))
        )
    }

    @Test
    fun emptyLocalTranscriptDoesNotGuessBetweenDivergentRemoteBranches() {
        val first = listOf(TranscriptSegment(0L, 1_000L, "Bản thứ nhất", "speaker-0"))
        val second = listOf(TranscriptSegment(0L, 1_000L, "Bản thứ hai", "speaker-0"))

        assertEquals(null, recoverSingleRemoteTranscriptWhenLocalEmpty(emptyList(), listOf(first, second)))
        assertEquals(null, recoverSingleRemoteTranscriptWhenLocalEmpty(first, listOf(second)))
    }

}
