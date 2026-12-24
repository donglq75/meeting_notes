package com.donglq.meetingnote.sync.provider

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class GraphDeltaCatalogStoreFailureTest {

    @Test
    fun failedLaterPageDoesNotCommitPartialCatalogOrAdvanceCheckpoint() = runBlocking {
        val directory = Files.createTempDirectory("mnote-delta-partial").toFile()
        val checkpointA = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=checkpoint-a"
        val nextPage = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?skip=page-2"
        val checkpointB = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=checkpoint-b"
        val initialEndpoint = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?\$select=id,name,size,lastModifiedDateTime,eTag,file"
        var checkpointCalls = 0
        var nextPageCalls = 0
        val http = GraphHttpClient { _, url, _, _, _ ->
            when {
                url.endsWith("/me/drive/root:/MeetingNoteVault") ->
                    GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
                url.endsWith("/me/drive?\$select=id") ->
                    GraphHttpResponse(200, """{"id":"drive-1"}""".toByteArray())
                url == initialEndpoint ->
                    GraphHttpResponse(200, """{"value":[
                        {"id":"old-item","name":"m_1111111111111111.mnv","size":100,"eTag":"old"}
                    ],"@odata.deltaLink":"$checkpointA"}""".toByteArray())
                url == checkpointA -> {
                    checkpointCalls++
                    if (checkpointCalls == 1) {
                        GraphHttpResponse(200, """{"value":[
                            {"id":"old-item","deleted":{}},
                            {"id":"new-item","name":"m_2222222222222222.mnv","size":200,"eTag":"new"}
                        ],"@odata.nextLink":"$nextPage"}""".toByteArray())
                    } else {
                        GraphHttpResponse(200, """{"value":[
                            {"id":"old-item","deleted":{}},
                            {"id":"new-item","name":"m_2222222222222222.mnv","size":200,"eTag":"new"}
                        ],"@odata.deltaLink":"$checkpointB"}""".toByteArray())
                    }
                }
                url == nextPage -> {
                    nextPageCalls++
                    GraphHttpResponse(503, """{"error":{"code":"serviceUnavailable"}}""".toByteArray())
                }
                url == checkpointB ->
                    GraphHttpResponse(200, """{"value":[],"@odata.deltaLink":"$checkpointB"}""".toByteArray())
                else -> error("Unexpected Graph request: $url")
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "token" }, http = http)
        val store = GraphDeltaCatalogStore(directory)

        assertEquals(
            listOf("m_1111111111111111"),
            store.refresh(provider).map { it.objectId }
        )

        val failed = runCatching { store.refresh(provider) }
        assertTrue("A failed later page must fail the refresh", failed.isFailure)

        // Retry must resume from the last committed checkpoint, not the uncommitted nextLink.
        val recovered = store.refresh(provider)
        assertEquals(listOf("m_2222222222222222"), recovered.map { it.objectId })
        assertEquals(2, checkpointCalls)
        assertEquals(1, nextPageCalls)

        // The newly committed checkpoint is now used on the next no-change pass.
        assertEquals(recovered, store.refresh(provider))
        directory.deleteRecursively()
        Unit
    }
}
