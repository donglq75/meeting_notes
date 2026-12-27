package com.donglq.meetingnote.sync

/**
 * Opaque identity fields carried by an encrypted deletion marker.
 * A remote marker covers a local tombstone only when it contains every
 * non-empty identity field known by that local tombstone.
 */
internal data class DeletionMarkerIdentity(
    val sessionId: String = "",
    val uriHash: String = "",
    val fingerprint: String = ""
)

internal object DeletionMarkerCoverage {
    fun covers(existing: DeletionMarkerIdentity, required: DeletionMarkerIdentity): Boolean {
        if (required.sessionId.isNotBlank() && existing.sessionId != required.sessionId) return false
        if (required.uriHash.isNotBlank() && existing.uriHash != required.uriHash) return false
        if (required.fingerprint.isNotBlank() && existing.fingerprint != required.fingerprint) return false
        return required.sessionId.isNotBlank() ||
            required.uriHash.isNotBlank() ||
            required.fingerprint.isNotBlank()
    }
}
