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
                url.contains("/children?") ->
                    GraphHttpResponse(
                        200,
                        """{"value":[
                            {"name":"m_0123456789abcdef.mnv","size":120,"eTag":"etag-1"},
                            {"name":"c_0123456789abcdef.mnv","size":2048,"eTag":"etag-2"},
                            {"name":"not-a-vault-object.txt","size":1}
                        ],"@odata.nextLink":"$nextLink"}""".toByteArray()
                    )
                url == nextLink ->
                    GraphHttpResponse(
                        200,
                        """{"value":[{"name":"d_0123456789abcdef.mnv","size":90,"eTag":"etag-3"}]}""".toByteArray()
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
}
