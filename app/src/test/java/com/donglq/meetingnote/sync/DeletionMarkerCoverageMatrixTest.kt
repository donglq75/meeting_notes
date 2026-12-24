package com.donglq.meetingnote.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletionMarkerCoverageMatrixTest {

    @Test
    fun enrichedMarkerCoversEverySubsetOfItsKnownIdentity() {
        val complete = DeletionMarkerIdentity("session-1", "uri-1", "fingerprint-1")
        assertTrue(DeletionMarkerCoverage.covers(complete, DeletionMarkerIdentity("session-1")))
        assertTrue(DeletionMarkerCoverage.covers(complete, DeletionMarkerIdentity(uriHash = "uri-1")))
        assertTrue(DeletionMarkerCoverage.covers(complete, DeletionMarkerIdentity(fingerprint = "fingerprint-1")))
        assertTrue(DeletionMarkerCoverage.covers(complete, DeletionMarkerIdentity("session-1", "uri-1")))
        assertTrue(DeletionMarkerCoverage.covers(complete, DeletionMarkerIdentity("session-1", fingerprint = "fingerprint-1")))
        assertTrue(DeletionMarkerCoverage.covers(complete, DeletionMarkerIdentity(uriHash = "uri-1", fingerprint = "fingerprint-1")))
        Unit
    }

    @Test
    fun markerMissingAnyRequiredIdentityFieldDoesNotCoverTombstone() {
        val required = DeletionMarkerIdentity("session-1", "uri-1", "fingerprint-1")
        assertFalse(DeletionMarkerCoverage.covers(DeletionMarkerIdentity("session-1", "uri-1"), required))
        assertFalse(DeletionMarkerCoverage.covers(DeletionMarkerIdentity("session-1", fingerprint = "fingerprint-1"), required))
        assertFalse(DeletionMarkerCoverage.covers(DeletionMarkerIdentity(uriHash = "uri-1", fingerprint = "fingerprint-1"), required))
        Unit
    }

    @Test
    fun mismatchedKnownIdentityNeverCoversEvenWhenOtherFieldsMatch() {
        val required = DeletionMarkerIdentity("session-1", "uri-1", "fingerprint-1")
        assertFalse(DeletionMarkerCoverage.covers(DeletionMarkerIdentity("session-2", "uri-1", "fingerprint-1"), required))
        assertFalse(DeletionMarkerCoverage.covers(DeletionMarkerIdentity("session-1", "uri-2", "fingerprint-1"), required))
        assertFalse(DeletionMarkerCoverage.covers(DeletionMarkerIdentity("session-1", "uri-1", "fingerprint-2"), required))
        Unit
    }

    @Test
    fun emptyMarkerAndEmptyRequirementAreNeverConsideredCovered() {
        val empty = DeletionMarkerIdentity()
        assertFalse(DeletionMarkerCoverage.covers(empty, empty))
        assertFalse(DeletionMarkerCoverage.covers(DeletionMarkerIdentity("session-1"), empty))
        Unit
    }
}
