package com.donglq.meetingnote.sync

/**
 * A stored fingerprint may use either the current canonical workspace serializer
 * or the historical map-iteration serializer. Blank fingerprints belong to
 * legacy manifests that predate authenticated payload fingerprints.
 */
internal fun matchesStoredSessionFingerprint(
    stored: String,
    canonical: String,
    legacy: String,
    preIdentityCanonical: String = legacy
): Boolean = stored.isBlank() || stored == canonical || stored == legacy || stored == preIdentityCanonical
