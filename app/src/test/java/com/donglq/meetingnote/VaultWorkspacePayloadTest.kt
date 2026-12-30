package com.donglq.meetingnote

import com.donglq.meetingnote.sync.mergeWorkspacePayload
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
}
