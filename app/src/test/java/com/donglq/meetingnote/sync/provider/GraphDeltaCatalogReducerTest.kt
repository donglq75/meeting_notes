package com.donglq.meetingnote.sync.provider

import org.junit.Assert.assertEquals
import org.junit.Test

class GraphDeltaCatalogReducerTest {
    @Test
    fun removesDeletedItemsByGraphIdEvenWithoutFilename() {
        val catalog = linkedMapOf(
            "m_1111111111111111" to RemoteObject("m_1111111111111111", "e1", 10, null, "graph-1"),
            "c_2222222222222222" to RemoteObject("c_2222222222222222", "e2", 20, null, "graph-2")
        )

        GraphDeltaCatalogReducer.applyPage(
            catalog,
            GraphDeltaPage(emptyList(), listOf("graph-1"), null, "delta")
        )

        assertEquals(listOf("c_2222222222222222"), catalog.keys.toList())
    }

    @Test
    fun upsertReplacesSameObjectIdAndPreservesOtherObjects() {
        val catalog = linkedMapOf(
            "m_1111111111111111" to RemoteObject("m_1111111111111111", "old", 10, null, "graph-1"),
            "c_2222222222222222" to RemoteObject("c_2222222222222222", "keep", 20, null, "graph-2")
        )
        val replacement = RemoteObject("m_1111111111111111", "new", 30, 300L, "graph-1")

        GraphDeltaCatalogReducer.applyPage(
            catalog,
            GraphDeltaPage(listOf(replacement), emptyList(), null, "delta")
        )

        assertEquals(replacement, catalog["m_1111111111111111"])
        assertEquals("keep", catalog["c_2222222222222222"]?.revision)
    }

    @Test
    fun upsertWithSameGraphIdReplacesRenamedObjectId() {
        val catalog = linkedMapOf(
            "m_1111111111111111" to RemoteObject("m_1111111111111111", "old", 10, null, "graph-shared"),
            "c_2222222222222222" to RemoteObject("c_2222222222222222", "keep", 20, null, "graph-other")
        )
        val renamed = RemoteObject("m_3333333333333333", "new", 30, 300L, "graph-shared")

        GraphDeltaCatalogReducer.applyPage(
            catalog,
            GraphDeltaPage(listOf(renamed), emptyList(), null, "delta")
        )

        assertEquals(listOf("c_2222222222222222", "m_3333333333333333"), catalog.keys.sorted())
        assertEquals(renamed, catalog[renamed.objectId])
    }

    @Test
    fun deletionIsAppliedBeforeUpsertsInTheSamePage() {
        val catalog = linkedMapOf(
            "m_1111111111111111" to RemoteObject("m_1111111111111111", "old", 10, null, "graph-1")
        )
        val recreated = RemoteObject("m_1111111111111111", "new", 40, 400L, "graph-1")

        GraphDeltaCatalogReducer.applyPage(
            catalog,
            GraphDeltaPage(listOf(recreated), listOf("graph-1"), null, "delta")
        )

        assertEquals(mapOf(recreated.objectId to recreated), catalog)
    }
}
