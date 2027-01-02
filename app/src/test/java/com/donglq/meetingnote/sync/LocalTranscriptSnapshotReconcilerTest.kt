package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalTranscriptSnapshotReconcilerTest {
    private fun segment(start: Long, end: Long, text: String, speaker: String? = null) =
        TranscriptSegment(start, end, text, speaker)

    @Test
    fun emptyCallerUsesPersistedSnapshot() {
        val persisted = listOf(segment(0, 1000, "hello"))
        assertEquals(persisted, LocalTranscriptSnapshotReconciler.merge(emptyList(), persisted))
    }

    @Test
    fun emptyPersistedUsesCallerSnapshot() {
        val caller = listOf(segment(0, 1000, "hello"))
        assertEquals(caller, LocalTranscriptSnapshotReconciler.merge(caller, emptyList()))
    }

    @Test
    fun longerPersistedSnapshotWinsWhenCallerIsOrderedSubset() {
        val first = segment(0, 1000, "hello", "speaker-0")
        val second = segment(1000, 2000, "world", "speaker-1")
        assertEquals(
            listOf(first, second),
            LocalTranscriptSnapshotReconciler.merge(listOf(first), listOf(first, second))
        )
    }

    @Test
    fun longerCallerSnapshotWinsWhenPersistedIsOrderedSubset() {
        val first = segment(0, 1000, "hello")
        val second = segment(1000, 2000, "world")
        assertEquals(
            listOf(first, second),
            LocalTranscriptSnapshotReconciler.merge(listOf(first, second), listOf(first))
        )
    }

    @Test
    fun divergentSnapshotsReturnNullInsteadOfChoosingOne() {
        assertNull(
            LocalTranscriptSnapshotReconciler.merge(
                listOf(segment(0, 1000, "caller edit")),
                listOf(segment(0, 1000, "persisted edit"))
            )
        )
    }

    @Test
    fun speakerAssignmentIsPartOfSyncedSegmentIdentity() {
        assertNull(
            LocalTranscriptSnapshotReconciler.merge(
                listOf(segment(0, 1000, "hello", "speaker-0")),
                listOf(segment(0, 1000, "hello", "speaker-1"))
            )
        )
    }

    @Test
    fun subsetMustRemainInOrder() {
        assertNull(
            LocalTranscriptSnapshotReconciler.merge(
                listOf(segment(0, 1000, "first"), segment(1000, 2000, "second")),
                listOf(segment(1000, 2000, "second"), segment(0, 1000, "first"))
            )
        )
    }
}
