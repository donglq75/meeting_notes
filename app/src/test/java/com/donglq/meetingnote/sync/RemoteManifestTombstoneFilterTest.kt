package com.donglq.meetingnote.sync

import com.donglq.meetingnote.DeletedSessionStore
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteManifestTombstoneFilterTest {
    private fun candidate(sessionId: String, fingerprint: String = "") =
        RemoteManifestTombstoneCandidate(sessionId, fingerprint)

    private fun tombstone(sessionId: String, fingerprint: String = "") =
        DeletedSessionStore.Tombstone(sessionId, "uri-hash", 1L, fingerprint)

    @Test
    fun emptyInputsReturnNoVisibleIndicesWhenThereAreNoCandidates() {
        assertEquals(
            emptyList<Int>(),
            RemoteManifestTombstoneFilter.visibleIndices(emptyList(), listOf(tombstone("deleted")))
        )
    }

    @Test
    fun noTombstonesPreserveEveryCandidateInOriginalOrder() {
        assertEquals(
            listOf(0, 1, 2),
            RemoteManifestTombstoneFilter.visibleIndices(
                listOf(candidate("a"), candidate("b"), candidate("c")),
                emptyList()
            )
        )
    }

    @Test
    fun matchingSessionIdSuppressesManifestEvenWhenFingerprintDiffers() {
        assertEquals(
            listOf(1),
            RemoteManifestTombstoneFilter.visibleIndices(
                listOf(candidate("deleted", "new-content"), candidate("other", "same-content")),
                listOf(tombstone("deleted", "old-content"))
            )
        )
    }

    @Test
    fun differentNonblankSessionIdsDoNotMatchByFingerprint() {
        assertEquals(
            listOf(0),
            RemoteManifestTombstoneFilter.visibleIndices(
                listOf(candidate("independent", "same-content")),
                listOf(tombstone("deleted", "same-content"))
            )
        )
    }

    @Test
    fun legacyFingerprintFallbackIsCaseInsensitive() {
        assertEquals(
            emptyList<Int>(),
            RemoteManifestTombstoneFilter.visibleIndices(
                listOf(candidate("", "ABCDEF")),
                listOf(tombstone("deleted", "abcdef"))
            )
        )
    }

    @Test
    fun blankLegacyFingerprintDoesNotSuppressManifest() {
        assertEquals(
            listOf(0),
            RemoteManifestTombstoneFilter.visibleIndices(
                listOf(candidate("", "")),
                listOf(tombstone("", ""))
            )
        )
    }
}
