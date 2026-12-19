package com.donglq.meetingnote.sync.engine

/**
 * Causality metadata for one encrypted meeting revision.
 *
 * These values are serialized inside the encrypted manifest only. They must
 * never be copied into OneDrive filenames or plaintext cloud metadata.
 */
internal data class SyncRevisionHead(
    val sessionId: String,
    val revisionId: String,
    val parentRevisionId: String?,
    val deviceId: String,
    val sequence: Long,
    val deleted: Boolean
) {
    init {
        require(sessionId.isNotBlank())
        require(revisionId.isNotBlank())
        require(deviceId.isNotBlank())
        require(sequence >= 1L)
    }
}

internal enum class SyncAction {
    NO_CHANGE,
    UPLOAD_LOCAL,
    DOWNLOAD_REMOTE,
    APPLY_REMOTE_TOMBSTONE,
    UPLOAD_LOCAL_TOMBSTONE,
    KEEP_BOTH_CONFLICT
}

/**
 * Conservative two-device reconciliation.
 *
 * A missing local file is never interpreted as a delete. Deletion must be an
 * explicit encrypted tombstone. Concurrent edits (including edit-vs-delete)
 * are preserved as conflicts rather than silently overwriting either side.
 */
internal object VaultSyncReconciler {
    fun decide(local: SyncRevisionHead?, remote: SyncRevisionHead?): SyncAction {
        if (local == null && remote == null) return SyncAction.NO_CHANGE
        if (local == null) {
            return if (remote!!.deleted) SyncAction.NO_CHANGE else SyncAction.DOWNLOAD_REMOTE
        }
        if (remote == null) {
            return if (local.deleted) SyncAction.UPLOAD_LOCAL_TOMBSTONE else SyncAction.UPLOAD_LOCAL
        }

        require(local.sessionId == remote.sessionId) { "Không thể đối chiếu hai phiên họp khác nhau." }

        if (local.revisionId == remote.revisionId) return SyncAction.NO_CHANGE

        // One side is a direct child of the other: this is a causally ordered update.
        if (remote.parentRevisionId == local.revisionId) {
            return if (remote.deleted) SyncAction.APPLY_REMOTE_TOMBSTONE
            else SyncAction.DOWNLOAD_REMOTE
        }
        if (local.parentRevisionId == remote.revisionId) {
            return if (local.deleted) SyncAction.UPLOAD_LOCAL_TOMBSTONE
            else SyncAction.UPLOAD_LOCAL
        }

        // Never infer ordering from wall-clock timestamps or sequence numbers
        // belonging to different devices.
        return SyncAction.KEEP_BOTH_CONFLICT
    }
}
