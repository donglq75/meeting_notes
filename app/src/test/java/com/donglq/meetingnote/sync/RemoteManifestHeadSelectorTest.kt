package com.donglq.meetingnote.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteManifestHeadSelectorTest {
    private fun candidate(
        objectId: String,
        updatedAt: Long,
        fingerprint: String = "same-fingerprint",
        payload: String = "legacy-payload"
    ) = RemoteManifestHeadCandidate(objectId, updatedAt, fingerprint, payload)

    @Test
    fun rejectsEmptyCandidates() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteManifestHeadSelector.selectIndex(emptyList())
        }
    }

    @Test
    fun selectsSingleCandidateWithoutRequiringEquivalenceMetadata() {
        assertEquals(
            0,
            RemoteManifestHeadSelector.selectIndex(
                listOf(candidate("object-a", 1, fingerprint = "", payload = "legacy"))
            )
        )
    }

    @Test
    fun validatesFingerprintsAndSelectsNewestThenSmallestObjectId() {
        val candidates = listOf(
            candidate("object-z", 10),
            candidate("object-b", 10),
            candidate("object-a", 9)
        )

        assertEquals(1, RemoteManifestHeadSelector.selectIndex(candidates))
    }

    @Test
    fun rejectsDifferentAuthenticatedFingerprints() {
        assertThrows(IllegalStateException::class.java) {
            RemoteManifestHeadSelector.selectIndex(
                listOf(candidate("object-a", 1), candidate("object-b", 2, fingerprint = "different"))
            )
        }
    }

    @Test
    fun legacyCandidatesRequireIdenticalManifestPayloads() {
        val identical = listOf(
            candidate("object-z", 10, fingerprint = "", payload = "{legacy}"),
            candidate("object-a", 11, fingerprint = "", payload = "{legacy}")
        )
        assertEquals(1, RemoteManifestHeadSelector.selectIndex(identical))

        assertThrows(IllegalStateException::class.java) {
            RemoteManifestHeadSelector.selectIndex(
                listOf(
                    candidate("object-a", 1, fingerprint = "", payload = "{one}"),
                    candidate("object-b", 2, fingerprint = "", payload = "{two}")
                )
            )
        }
    }
}
