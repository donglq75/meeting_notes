package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Test

class DeletedSessionStoreMergeTest {
    @Test fun onlyDraftWrittenAfterDeletionCanReviveLocalVisibility() {
        assertEquals(true, isFreshLocalDraftAfterDeletion(100L, 101L))
        assertEquals(false, isFreshLocalDraftAfterDeletion(100L, 100L))
        assertEquals(false, isFreshLocalDraftAfterDeletion(100L, 99L))
    }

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

    @Test fun applyingTheSameRemoteMarkerRepeatedlyIsIdempotent() {
        val marker = DeletedSessionStore.Tombstone("s1", "u1", 10L, "fp1")
        val once = mergeDeletionTombstones(emptyList(), marker)
        val twice = mergeDeletionTombstones(once, marker)
        var many = once
        repeat(5) { many = mergeDeletionTombstones(many, marker) }
        assertEquals(listOf(marker), once)
        assertEquals(once, twice)
        assertEquals(once, many)
    }

    @Test fun repeatedEnrichmentDoesNotCreateAdditionalLocalMarkers() {
        val legacy = DeletedSessionStore.Tombstone("s1", "u1", 10L, "")
        val enriched = DeletedSessionStore.Tombstone("s1", "u1", 20L, "fp1")
        val once = mergeDeletionTombstones(listOf(legacy), enriched)
        var repeated = once
        repeat(5) { repeated = mergeDeletionTombstones(repeated, enriched) }
        assertEquals(listOf(enriched), once)
        assertEquals(once, repeated)
    }

    @Test fun legacyUriMarkerAndEnrichedSessionMarkerConvergeToOneEntry() {
        val legacy = DeletedSessionStore.Tombstone("", "u1", 10L, "")
        val enriched = DeletedSessionStore.Tombstone("s1", "u1", 20L, "fp1")
        val once = mergeDeletionTombstones(listOf(legacy), enriched)
        val repeated = mergeDeletionTombstones(once, enriched)
        assertEquals(listOf(enriched), once)
        assertEquals(once, repeated)
    }
}
