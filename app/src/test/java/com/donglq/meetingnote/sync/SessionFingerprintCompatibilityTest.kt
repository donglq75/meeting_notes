package com.donglq.meetingnote.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionFingerprintCompatibilityTest {
    @Test fun acceptsCurrentCanonicalFingerprint() {
        assertTrue(matchesStoredSessionFingerprint("canonical", "canonical", "legacy"))
    }

    @Test fun acceptsHistoricalSerializerFingerprint() {
        assertTrue(matchesStoredSessionFingerprint("legacy", "canonical", "legacy"))
    }

    @Test fun acceptsPreIdentityCanonicalFingerprint() {
        assertTrue(matchesStoredSessionFingerprint("pre-identity", "canonical", "legacy", "pre-identity"))
    }

    @Test fun acceptsFingerprintlessLegacyManifest() {
        assertTrue(matchesStoredSessionFingerprint("", "canonical", "legacy"))
    }

    @Test fun rejectsUnrecognizedFingerprint() {
        assertFalse(matchesStoredSessionFingerprint("unexpected", "canonical", "legacy"))
    }
}
