package com.donglq.meetingnote.sync.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class GraphDeltaCatalogStateCodecTest {
    @Test
    fun roundTripsCatalogAndKeepsDeterministicObjectOrdering() {
        val objects = listOf(
            RemoteObject("m_2222222222222222", null, 20, null, null),
            RemoteObject("c_1111111111111111", "etag", 10, 123L, "graph-1")
        )

        val encoded = GraphDeltaCatalogStateCodec.encode("drive:folder", "opaque-delta", objects)
        val root = JSONObject(encoded)
        val decoded = GraphDeltaCatalogStateCodec.decode(encoded, "drive:folder")

        assertEquals(1, root.getInt("version"))
        assertEquals(listOf("c_1111111111111111", "m_2222222222222222"),
            (0 until root.getJSONArray("objects").length()).map { root.getJSONArray("objects").getJSONObject(it).getString("objectId") })
        assertEquals(GraphDeltaCatalogState("opaque-delta", objects.sortedBy { it.objectId }), decoded)
    }

    @Test
    fun rejectsWrongVersionScopeAndMissingCheckpoint() {
        assertNull(GraphDeltaCatalogStateCodec.decode("""{"version":2,"scope":"s","deltaLink":"d"}""", "s"))
        assertNull(GraphDeltaCatalogStateCodec.decode("""{"version":1,"scope":"other","deltaLink":"d"}""", "s"))
        assertNull(GraphDeltaCatalogStateCodec.decode("""{"version":1,"scope":"s","deltaLink":""}""", "s"))
    }

    @Test
    fun skipsMalformedAndBlankObjectEntriesLikeLegacyReader() {
        val json = """{"version":1,"scope":"s","deltaLink":"d","objects":[null,{},{"objectId":""},{"objectId":"m_1111111111111111","sizeBytes":7}]}"""

        val decoded = GraphDeltaCatalogStateCodec.decode(json, "s")

        assertEquals(
            listOf(RemoteObject("m_1111111111111111", null, 7, null, null)),
            decoded?.objects
        )
    }

    @Test
    fun malformedJsonReturnsNull() {
        assertNull(GraphDeltaCatalogStateCodec.decode("{not-json", "s"))
        assertTrue(GraphDeltaCatalogStateCodec.encode("s", "d", emptyList()).isNotBlank())
    }
}
