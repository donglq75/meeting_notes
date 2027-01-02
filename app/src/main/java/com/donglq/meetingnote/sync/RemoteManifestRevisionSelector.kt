package com.donglq.meetingnote.sync

/**
 * Pure selection of all entries at the greatest revision.
 *
 * Keeping every tied index is intentional: callers must validate equivalent
 * heads rather than silently choosing one when the payloads may diverge.
 */
internal object RemoteManifestRevisionSelector {
    fun highestRevisionIndices(revisions: List<Long>): List<Int> {
        val highest = revisions.maxOrNull() ?: return emptyList()
        return revisions.indices.filter { revisions[it] == highest }
    }
}
