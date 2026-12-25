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
    fun matchingFingerprintDeletesLegacyAliasWithDifferentSessionId() {
        assertEquals(
            LocalTombstoneAction.DELETE,
            classifyLocalTombstoneMatch("legacy-alias", "fp-a", "deleted-session", "fp-a")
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
}
