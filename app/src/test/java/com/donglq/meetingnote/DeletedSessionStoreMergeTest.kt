package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Test

class DeletedSessionStoreMergeTest {
    @Test fun weakerRemoteMarkerCannotEraseLocalFingerprint() {
        val local = DeletedSessionStore.Tombstone("s1", "u1", 20L, "fp1")
        val remote = DeletedSessionStore.Tombstone("s1", "u1", 10L, "")
        assertEquals(listOf(local), mergeDeletionTombstones(listOf(local), remote))
    }

    @Test fun enrichedRemoteMarkerUpgradesLegacyLocalMarker() {
        val legacy = DeletedSessionStore.Tombstone("s1", "u1", 10L, "")
        val enriched = DeletedSessionStore.Tombstone("s1", "u1", 20L, "fp1")
        assertEquals(listOf(enriched), mergeDeletionTombstones(listOf(legacy), enriched))
    }

    @Test fun differentSessionIdsOnSameUriAreNotCollapsed() {
        val old = DeletedSessionStore.Tombstone("s1", "u1", 10L, "fp1")
        val next = DeletedSessionStore.Tombstone("s2", "u1", 20L, "fp2")
        assertEquals(listOf(old, next), mergeDeletionTombstones(listOf(old), next))
    }

    @Test fun uriOnlyRemoteMarkerEnrichesMatchingLocalRecordWithoutErasingSessionId() {
        val local = DeletedSessionStore.Tombstone("s1", "u1", 20L, "fp1")
        val remote = DeletedSessionStore.Tombstone("", "u1", 10L, "")
        assertEquals(listOf(local), mergeDeletionTombstones(listOf(local), remote))
    }
}
