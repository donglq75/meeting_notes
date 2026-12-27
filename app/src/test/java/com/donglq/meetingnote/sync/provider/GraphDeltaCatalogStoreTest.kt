package com.donglq.meetingnote.sync.provider

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class GraphDeltaCatalogStoreTest {

    @Test
    fun persistsCheckpointAndAppliesChangedAndDeletedItemsByGraphId() = runBlocking {
        val directory = Files.createTempDirectory("mnote-delta-test").toFile()
        val firstNext = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?skip=2"
        val firstDelta = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=checkpoint-1"
        val secondDelta = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=checkpoint-2"
        val calls = mutableListOf<String>()
        var incrementalRound = false
        val http = GraphHttpClient { _, url, _, _, _ ->
            calls += url
            when {
                url.endsWith("/me/drive/root:/MeetingNoteVault") ->
                    GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
                url.endsWith("/me/drive?\$select=id") ->
                    GraphHttpResponse(200, """{"id":"drive-1"}""".toByteArray())
                url == firstNext ->
                    GraphHttpResponse(200, """{"value":[
                        {"id":"item-2","name":"c_2222222222222222.mnv","size":200,"eTag":"e2"}
                    ],"@odata.deltaLink":"$firstDelta"}""".toByteArray())
                url == firstDelta -> {
                    incrementalRound = true
                    GraphHttpResponse(200, """{"value":[
                        {"id":"item-1","deleted":{}},
                        {"id":"item-3","name":"m_3333333333333333.mnv","size":300,"eTag":"e3"}
                    ],"@odata.deltaLink":"$secondDelta"}""".toByteArray())
                }
                url == secondDelta ->
                    GraphHttpResponse(200, """{"value":[],"@odata.deltaLink":"$secondDelta"}""".toByteArray())
                url.contains("/delta?") && !incrementalRound ->
                    GraphHttpResponse(200, """{"value":[
                        {"id":"item-1","name":"m_1111111111111111.mnv","size":100,"eTag":"e1"}
                    ],"@odata.nextLink":"$firstNext"}""".toByteArray())
                else -> error("Unexpected Graph request: $url")
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "token" }, http = http)
        val store = GraphDeltaCatalogStore(directory)

        val initial = store.refresh(provider)
        assertEquals(
            listOf("c_2222222222222222", "m_1111111111111111"),
            initial.map { it.objectId }.sorted()
        )
        val updated = store.refresh(provider)
        assertEquals(listOf("c_2222222222222222", "m_3333333333333333"), updated.map { it.objectId }.sorted())
        assertEquals(updated, store.refresh(provider))
        assertTrue(calls.contains(firstDelta))
        assertTrue(calls.contains(secondDelta))
        directory.deleteRecursively()
        Unit
    }

    @Test
    fun confirmedMissingObjectCanBePrunedWithoutResettingDeltaCheckpoint() = runBlocking {
        val directory = Files.createTempDirectory("mnote-delta-prune").toFile()
        val delta = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=stable"
        var initialDelta = true
        val http = GraphHttpClient { _, url, _, _, _ ->
            when {
                url.endsWith("/me/drive/root:/MeetingNoteVault") ->
                    GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
                url.endsWith("/me/drive?\$select=id") ->
                    GraphHttpResponse(200, """{"id":"drive-1"}""".toByteArray())
                url.contains("/delta?") && initialDelta -> {
                    initialDelta = false
                    GraphHttpResponse(200, """{"value":[
                        {"id":"item-1","name":"d_1111111111111111.mnv","size":90,"eTag":"e1"},
                        {"id":"item-2","name":"m_2222222222222222.mnv","size":120,"eTag":"e2"}
                    ],"@odata.deltaLink":"$delta"}""".toByteArray())
                }
                url == delta ->
                    GraphHttpResponse(200, """{"value":[],"@odata.deltaLink":"$delta"}""".toByteArray())
                else -> error("Unexpected Graph request: $url")
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "token" }, http = http)
        val store = GraphDeltaCatalogStore(directory)
        val initial = store.refresh(provider)
        assertEquals(2, initial.size)

        assertTrue(store.removeConfirmedMissingObject(provider, "d_1111111111111111"))
        assertEquals(listOf("m_2222222222222222"), store.refresh(provider).map { it.objectId })
        assertEquals(false, store.removeConfirmedMissingObject(provider, "d_1111111111111111"))

        directory.deleteRecursively()
        Unit
    }

    @Test
    fun concurrentMissingObjectsArePrunedWithoutCollidingTemporaryFiles() = runBlocking {
        val directory = Files.createTempDirectory("mnote-delta-concurrent").toFile()
        val delta = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=concurrent"
        val ids = (1..12).map { "m_" + it.toString().padStart(16, '0') }
        var initialDelta = true
        val http = GraphHttpClient { _, url, _, _, _ ->
            when {
                url.endsWith("/me/drive/root:/MeetingNoteVault") ->
                    GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
                url.endsWith("/me/drive?\$select=id") ->
                    GraphHttpResponse(200, """{"id":"drive-1"}""".toByteArray())
                url.contains("/delta?") && initialDelta -> {
                    initialDelta = false
                    val items = ids.mapIndexed { index, id ->
                        """{"id":"item-$index","name":"$id.mnv","size":120,"eTag":"e$index"}"""
                    }.joinToString(",")
                    GraphHttpResponse(200, """{"value":[$items],"@odata.deltaLink":"$delta"}""".toByteArray())
                }
                url == delta ->
                    GraphHttpResponse(200, """{"value":[],"@odata.deltaLink":"$delta"}""".toByteArray())
                else -> error("Unexpected Graph request: $url")
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "token" }, http = http)
        val store = GraphDeltaCatalogStore(directory)
        assertEquals(ids.sorted(), store.refresh(provider).map { it.objectId }.sorted())

        coroutineScope {
            ids.map { id ->
                async { assertTrue(store.removeConfirmedMissingObject(provider, id)) }
            }.awaitAll()
        }
        assertTrue(store.refresh(provider).isEmpty())
        directory.deleteRecursively()
        Unit
    }

    @Test
    fun expiredCheckpointRebuildsCatalogWithoutRetainingStaleObjects() = runBlocking {
        val directory = Files.createTempDirectory("mnote-delta-expired").toFile()
        val oldDelta = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=old"
        val freshDelta = "https://graph.microsoft.com/v1.0/me/drive/items/folder-1/delta?token=fresh"
        var initialRound = true
        val calls = mutableListOf<String>()
        val http = GraphHttpClient { _, url, _, _, _ ->
            calls += url
            when {
                url.endsWith("/me/drive/root:/MeetingNoteVault") ->
                    GraphHttpResponse(200, """{"id":"folder-1"}""".toByteArray())
                url.endsWith("/me/drive?\$select=id") ->
                    GraphHttpResponse(200, """{"id":"drive-1"}""".toByteArray())
                url == oldDelta ->
                    GraphHttpResponse(410, """{"error":{"code":"syncStateNotFound"}}""".toByteArray())
                url.contains("/delta?") && initialRound -> {
                    initialRound = false
                    GraphHttpResponse(200, """{"value":[
                        {"id":"old-item","name":"m_1111111111111111.mnv","size":100,"eTag":"old"}
                    ],"@odata.deltaLink":"$oldDelta"}""".toByteArray())
                }
                url.contains("/delta?") ->
                    GraphHttpResponse(200, """{"value":[
                        {"id":"new-item","name":"m_2222222222222222.mnv","size":200,"eTag":"new"}
                    ],"@odata.deltaLink":"$freshDelta"}""".toByteArray())
                else -> error("Unexpected Graph request: $url")
            }
        }
        val provider = OneDriveGraphStorageProvider(accessToken = { "token" }, http = http)
        val store = GraphDeltaCatalogStore(directory)

        assertEquals(listOf("m_1111111111111111"), store.refresh(provider).map { it.objectId })
        assertEquals(listOf("m_2222222222222222"), store.refresh(provider).map { it.objectId })
        assertTrue(calls.contains(oldDelta))
        directory.deleteRecursively()
        Unit
    }
}
