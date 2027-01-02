package com.donglq.meetingnote.sync

import com.donglq.meetingnote.DeletedSessionStore
import com.donglq.meetingnote.isSessionCoveredByDeletionTombstone

/** Minimal authenticated identity fields needed for remote deletion filtering. */
internal data class RemoteManifestTombstoneCandidate(
    val sessionId: String,
    val contentFingerprint: String
)

/**
 * Purely identifies remote manifests suppressed by local deletion markers.
 *
 * The shared tombstone matcher remains the source of truth for identity rules:
 * a matching nonblank session ID is authoritative, while fingerprints are
 * only a compatibility fallback for legacy records without a shared ID.
 */
internal object RemoteManifestTombstoneFilter {
    fun visibleIndices(
        candidates: List<RemoteManifestTombstoneCandidate>,
        tombstones: List<DeletedSessionStore.Tombstone>
    ): List<Int> = candidates.indices.filter { index ->
        val candidate = candidates[index]
        tombstones.none { tombstone ->
            isSessionCoveredByDeletionTombstone(
                sessionId = candidate.sessionId,
                fingerprint = candidate.contentFingerprint,
                tombstone = tombstone
            )
        }
    }
}
