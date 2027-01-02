package com.donglq.meetingnote.sync

internal enum class ChunkCleanupDisposition {
    DELETE_UNCOMMITTED,
    PRESERVE_AMBIGUOUS,
    NONE
}

/**
 * A manifest upload can fail after Graph has committed the request but before
 * the client receives its response. In that case, deleting its chunks could
 * corrupt a remotely committed session.
 */
internal fun chunkCleanupDisposition(
    manifestUploadAttempted: Boolean,
    manifestCommitted: Boolean
): ChunkCleanupDisposition = when {
    manifestCommitted -> ChunkCleanupDisposition.NONE
    manifestUploadAttempted -> ChunkCleanupDisposition.PRESERVE_AMBIGUOUS
    else -> ChunkCleanupDisposition.DELETE_UNCOMMITTED
}
