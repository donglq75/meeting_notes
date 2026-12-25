package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalTombstoneMatchTest {
    @Test
    fun exactSessionAndFingerprintIsDeleted() {
        assertEquals(
            LocalTombstoneAction.DELETE,
            classifyLocalTombstoneMatch("session-a", "fp-a", "session-a", "fp-a")
        )
    }

    @Test
    fun matchingSessionIdDeletesEvenWhenLocalContentWasEditedOffline() {
        assertEquals(
            LocalTombstoneAction.DELETE,
            classifyLocalTombstoneMatch("session-a", "fp-new", "session-a", "fp-old")
        )
    }

    @Test
    fun differentKnownSessionIdsArePreservedEvenWhenFingerprintsMatch() {
        assertEquals(
            LocalTombstoneAction.NONE,
            classifyLocalTombstoneMatch("session-b", "same-fingerprint", "session-a", "same-fingerprint")
        )
    }

    @Test
    fun fingerprintFallbackMatchesWhenLocalSessionIdIsMissing() {
        assertEquals(
            LocalTombstoneAction.DELETE,
            classifyLocalTombstoneMatch("", "fp-a", "session-a", "fp-a")
        )
    }

    @Test
    fun fingerprintFallbackMatchesWhenTombstoneSessionIdIsMissing() {
        assertEquals(
            LocalTombstoneAction.DELETE,
            classifyLocalTombstoneMatch("session-a", "fp-a", "", "fp-a")
        )
    }

    @Test
    fun unrelatedLocalPayloadIsPreserved() {
        assertEquals(
            LocalTombstoneAction.NONE,
            classifyLocalTombstoneMatch("session-b", "fp-b", "session-a", "fp-a")
        )
    }

    @Test
    fun legacySessionOnlyTombstoneStillMatchesItsExactSession() {
        assertEquals(
            LocalTombstoneAction.DELETE,
            classifyLocalTombstoneMatch("session-a", "fp-a", "session-a", "")
        )
    }

    @Test
    fun matchingSessionIdDeletesEvenWhenLocalFingerprintIsUnknown() {
        assertEquals(
            LocalTombstoneAction.DELETE,
            classifyLocalTombstoneMatch("session-a", "", "session-a", "fp-a")
        )
    }

    @Test
    fun remoteManifestWithDifferentSessionIdSurvivesMatchingFingerprintTombstone() {
        val marker = DeletedSessionStore.Tombstone("deleted-session", "uri-a", 10L, "shared-fingerprint")
        assertEquals(
            false,
            isSessionCoveredByDeletionTombstone("independent-session", "shared-fingerprint", marker)
        )
    }

    @Test
    fun remoteManifestWithExactSessionIdIsSuppressedAfterOfflineContentEdit() {
        val marker = DeletedSessionStore.Tombstone("deleted-session", "uri-a", 10L, "old-fingerprint")
        assertEquals(
            true,
            isSessionCoveredByDeletionTombstone("deleted-session", "new-fingerprint", marker)
        )
    }

    @Test
    fun legacyFingerprintMarkerStillSuppressesMatchingRemoteManifest() {
        val marker = DeletedSessionStore.Tombstone("", "uri-a", 10L, "legacy-fingerprint")
        assertEquals(
            true,
            isSessionCoveredByDeletionTombstone("session-a", "legacy-fingerprint", marker)
        )
    }

}
