package com.donglq.meetingnote.sync.provider

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneDriveGraphStorageProviderTest {

    @Test
    fun listObjectsFollowsGraphPaginationAndReusesResolvedFolder() = runBlocking {
        val calls = mutableListOf<Pair<String, String>>()
        val nextLink = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/children?%24skiptoken=page-2"
        val http = GraphHttpClient { method, url, _, _, _ ->
            calls += method to url
            when {
                url.endsWith("/me/drive/root:/MeetingNoteVault") ->
                    GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
                url == nextLink ->
                    GraphHttpResponse(
                        200,
                        """{"value":[{"name":"d_0123456789abcdef.mnv","size":90,"eTag":"etag-3"}]}""".toByteArray()
                    )
                url.contains("/children?") ->
                    GraphHttpResponse(
                        200,
                        """{"value":[
                            {"id":"item-manifest-1","name":"m_0123456789abcdef.mnv","size":120,"eTag":"etag-1"},
                            {"name":"c_0123456789abcdef.mnv","size":2048,"eTag":"etag-2"},
                            {"name":"not-a-vault-object.txt","size":1}
                        ],"@odata.nextLink":"$nextLink"}""".toByteArray()
                    )
                else -> error("Unexpected Graph request: $method $url")
            }
        }
        val provider = OneDriveGraphStorageProvider(
            accessToken = { "test-token" },
            http = http
        )

        val first = provider.listObjects()
        val second = provider.listObjects(first.continuationToken)

        assertEquals(listOf("m_0123456789abcdef", "c_0123456789abcdef"),
            first.objects.map { it.objectId })
        assertEquals(nextLink, first.continuationToken)
        assertEquals(listOf("d_0123456789abcdef"), second.objects.map { it.objectId })
        assertNull(second.continuationToken)
        assertEquals("etag-1", first.objects.first().revision)
        assertEquals(3, calls.size)
        assertTrue(calls[1].second.contains("/children?"))
        assertEquals(nextLink, calls[2].second)
        provider.close()
    }

    @Test
    fun rejectsNonGraphContinuationUrl() = runBlocking {
        val http = GraphHttpClient { _, url, _, _, _ ->
            if (url.endsWith("/me/drive/root:/MeetingNoteVault")) {
                GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
            } else {
                error("A non-Graph continuation URL must not be requested")
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "test-token" }, http = http)

        try {
            provider.listObjects("https://attacker.example/steal-token")
            throw AssertionError("Expected invalid continuation URL to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Graph"))
        }
    }


    @Test
    fun deltaFollowsPagesAndReturnsUpsertsDeletionsAndFinalCheckpoint() = runBlocking {
        val calls = mutableListOf<String>()
        val next = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?%24skiptoken=delta-page-2"
        val delta = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=opaque-final"
        val http = GraphHttpClient { method, url, _, _, _ ->
            calls += url
            when {
                url.endsWith("/me/drive/root:/MeetingNoteVault") ->
                    GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
                url == next -> GraphHttpResponse(200, """{"value":[
                    {"id":"item-chunk-2","name":"c_0123456789abcdef.mnv","size":2048,"eTag":"etag-2"},
                    {"id":"item-manifest-1","deleted":{}}
                ],"@odata.deltaLink":"$delta"}""".toByteArray())
                url.contains("/delta?") -> GraphHttpResponse(200, """{"value":[
                    {"id":"item-manifest-1","name":"m_0123456789abcdef.mnv","size":120,"eTag":"etag-1"}
                ],"@odata.nextLink":"$next"}""".toByteArray())
                else -> error("Unexpected Graph request: $method $url")
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "test-token" }, http = http)

        val first = provider.listDeltaPage()
        val second = provider.listDeltaPage(first.nextLink)

        assertEquals(listOf("m_0123456789abcdef"), first.upserts.map { it.objectId })
        assertEquals("item-manifest-1", first.upserts.single().graphItemId)
        assertEquals(next, first.nextLink)
        assertNull(first.deltaLink)
        assertEquals(listOf("c_0123456789abcdef"), second.upserts.map { it.objectId })
        assertEquals(listOf("item-manifest-1"), second.deletedItemIds)
        assertNull(second.nextLink)
        assertEquals(delta, second.deltaLink)
        assertEquals(3, calls.size)
        provider.close()
    }

    @Test
    fun expiredDeltaCheckpointIsReportedWithoutTreatingItAsEmptyCatalog() = runBlocking {
        val http = GraphHttpClient { _, url, _, _, _ ->
            if (url.endsWith("/me/drive/root:/MeetingNoteVault")) {
                GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
            } else {
                GraphHttpResponse(410, """{"error":{"code":"syncStateNotFound"}}""".toByteArray())
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "test-token" }, http = http)
        try {
            provider.listDeltaPage("https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=expired")
            throw AssertionError("Expected expired Graph Delta checkpoint")
        } catch (expected: GraphDeltaLinkExpiredException) {
            assertTrue(expected.message.orEmpty().contains("hết hạn"))
        }
        provider.close()
    }

    @Test
    fun rejectsNonGraphDeltaCheckpointBeforeSendingIt() = runBlocking {
        val http = GraphHttpClient { _, url, _, _, _ ->
            if (url.endsWith("/me/drive/root:/MeetingNoteVault")) {
                GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
            } else {
                error("A non-Graph delta URL must not be requested")
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "test-token" }, http = http)
        try {
            provider.listDeltaPage("https://attacker.example/steal-token")
            throw AssertionError("Expected invalid delta URL to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Graph"))
        }
        provider.close()
    }
}
