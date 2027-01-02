package com.donglq.meetingnote.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletionMarkerCoverageTest {
    @Test fun sessionOnlyMarkerDoesNotCoverFingerprintEnrichedTombstone() {
        val legacy = DeletionMarkerIdentity(sessionId = "s1", uriHash = "u1")
        val enriched = DeletionMarkerIdentity(sessionId = "s1", uriHash = "u1", fingerprint = "fp1")
        assertFalse(DeletionMarkerCoverage.covers(legacy, enriched))
    }

    @Test fun exactEnrichedMarkerCoversLocalTombstone() {
        val marker = DeletionMarkerIdentity("s1", "u1", "fp1")
        assertTrue(DeletionMarkerCoverage.covers(marker, marker))
    }

    @Test fun fingerprintOnlyMarkerCoversFingerprintOnlyTombstone() {
        val marker = DeletionMarkerIdentity(fingerprint = "fp1")
        assertTrue(DeletionMarkerCoverage.covers(marker, marker))
    }

    @Test fun sameFingerprintDoesNotCoverDifferentKnownSessionId() {
        val marker = DeletionMarkerIdentity(sessionId = "s1", fingerprint = "fp1")
        val required = DeletionMarkerIdentity(sessionId = "s2", fingerprint = "fp1")
        assertFalse(DeletionMarkerCoverage.covers(marker, required))
    }

    @Test fun uriOnlyMarkerDoesNotCoverFingerprintEnrichedMarker() {
        val legacy = DeletionMarkerIdentity(uriHash = "u1")
        val enriched = DeletionMarkerIdentity(uriHash = "u1", fingerprint = "fp1")
        assertFalse(DeletionMarkerCoverage.covers(legacy, enriched))
    }
}
