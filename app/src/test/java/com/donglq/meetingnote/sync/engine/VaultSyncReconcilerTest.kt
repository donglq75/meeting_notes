package com.donglq.meetingnote.sync.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class VaultSyncReconcilerTest {
    private fun head(
        revision: String,
        parent: String? = null,
        device: String = "device-a",
        deleted: Boolean = false
    ) = SyncRevisionHead(
        sessionId = "session-opaque",
        revisionId = revision,
        parentRevisionId = parent,
        deviceId = device,
        sequence = 1L,
        deleted = deleted
    )

    @Test fun emptySidesDoNothing() {
        assertEquals(SyncAction.NO_CHANGE, VaultSyncReconciler.decide(null, null))
    }

    @Test fun newLocalSessionUploads() {
        assertEquals(SyncAction.UPLOAD_LOCAL, VaultSyncReconciler.decide(head("r1"), null))
    }

    @Test fun remoteOnlySessionDownloads() {
        assertEquals(SyncAction.DOWNLOAD_REMOTE, VaultSyncReconciler.decide(null, head("r1")))
    }

    @Test fun identicalRevisionDoesNothing() {
        assertEquals(SyncAction.NO_CHANGE, VaultSyncReconciler.decide(head("r1"), head("r1", device = "device-b")))
    }

    @Test fun remoteChildDownloads() {
        assertEquals(SyncAction.DOWNLOAD_REMOTE, VaultSyncReconciler.decide(head("r1"), head("r2", "r1", "device-b")))
    }

    @Test fun localChildUploads() {
        assertEquals(SyncAction.UPLOAD_LOCAL, VaultSyncReconciler.decide(head("r2", "r1"), head("r1", device = "device-b")))
    }

    @Test fun concurrentEditsArePreservedAsConflict() {
        assertEquals(
            SyncAction.KEEP_BOTH_CONFLICT,
            VaultSyncReconciler.decide(head("local-r2", "r1"), head("remote-r2", "r1", "device-b"))
        )
    }

    @Test fun editVersusDeleteIsConflict() {
        assertEquals(
            SyncAction.KEEP_BOTH_CONFLICT,
            VaultSyncReconciler.decide(head("local-r2", "r1"), head("remote-delete", "r1", "device-b", deleted = true))
        )
    }

    @Test fun concurrentLocalDeleteVersusRemoteEditIsConflict() {
        assertEquals(
            SyncAction.KEEP_BOTH_CONFLICT,
            VaultSyncReconciler.decide(
                head("local-delete", "r1", deleted = true),
                head("remote-edit", "r1", "device-b")
            )
        )
    }

    @Test fun localTombstoneUploadsOnlyWhenItDescendsFromRemoteHead() {
        assertEquals(
            SyncAction.UPLOAD_LOCAL_TOMBSTONE,
            VaultSyncReconciler.decide(
                head("local-delete", "r1", deleted = true),
                head("r1", device = "device-b")
            )
        )
    }

    @Test fun remoteTombstoneAppliesOnlyWhenItDescendsFromLocalHead() {
        assertEquals(
            SyncAction.APPLY_REMOTE_TOMBSTONE,
            VaultSyncReconciler.decide(head("r1"), head("delete-r2", "r1", "device-b", deleted = true))
        )
    }

    @Test fun missingLocalFileIsNotADelete() {
        assertEquals(SyncAction.DOWNLOAD_REMOTE, VaultSyncReconciler.decide(null, head("r1")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun differentSessionsCannotBeCompared() {
        VaultSyncReconciler.decide(head("r1"), head("r2").copy(sessionId = "another-session"))
    }
}
