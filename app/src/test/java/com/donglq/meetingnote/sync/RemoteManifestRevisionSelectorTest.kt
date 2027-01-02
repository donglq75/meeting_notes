package com.donglq.meetingnote.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteManifestRevisionSelectorTest {
    @Test
    fun emptyRevisionsReturnNoIndices() {
        assertEquals(emptyList<Int>(), RemoteManifestRevisionSelector.highestRevisionIndices(emptyList()))
    }

    @Test
    fun selectsOnlyTheGreatestRevision() {
        assertEquals(
            listOf(1, 3),
            RemoteManifestRevisionSelector.highestRevisionIndices(listOf(2L, 5L, 3L, 5L, 1L))
        )
    }

    @Test
    fun preservesInputOrderForTiedHighestRevisions() {
        assertEquals(
            listOf(0, 1, 2),
            RemoteManifestRevisionSelector.highestRevisionIndices(listOf(7L, 7L, 7L))
        )
    }

    @Test
    fun selectsTheOnlyRevision() {
        assertEquals(
            listOf(0),
            RemoteManifestRevisionSelector.highestRevisionIndices(listOf(42L))
        )
    }
}
