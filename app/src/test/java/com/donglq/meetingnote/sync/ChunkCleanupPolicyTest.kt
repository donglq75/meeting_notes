package com.donglq.meetingnote.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class ChunkCleanupPolicyTest {
    @Test
    fun deletesChunksWhenManifestWasNeverSubmitted() {
        assertEquals(
            ChunkCleanupDisposition.DELETE_UNCOMMITTED,
            chunkCleanupDisposition(manifestUploadAttempted = false, manifestCommitted = false)
        )
    }

    @Test
    fun preservesChunksWhenManifestCommitResultIsAmbiguous() {
        assertEquals(
            ChunkCleanupDisposition.PRESERVE_AMBIGUOUS,
            chunkCleanupDisposition(manifestUploadAttempted = true, manifestCommitted = false)
        )
    }

    @Test
    fun doesNotCleanChunksAfterSuccessfulManifestCommit() {
        assertEquals(
            ChunkCleanupDisposition.NONE,
            chunkCleanupDisposition(manifestUploadAttempted = true, manifestCommitted = true)
        )
    }
}
