package com.donglq.meetingnote.sync.provider

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class RetryingGraphHttpClientTest {

    @Test
    fun retriesPutToSameObjectWithIdenticalCiphertextAfterTransientServerFailure() = runBlocking {
        val calls = mutableListOf<Triple<String, String, ByteArray?>>()
        val ciphertext = byteArrayOf(7, 3, 1, 9)
        val delegate = GraphHttpClient { method, url, _, body, _ ->
            calls += Triple(method, url, body?.copyOf())
            if (calls.size == 1) {
                GraphHttpResponse(503, byteArrayOf())
            } else {
                GraphHttpResponse(201, byteArrayOf())
            }
        }
        val client = RetryingGraphHttpClient(delegate, maxAttempts = 3, initialBackoffMillis = 0)

        val response = client.execute(
            "PUT",
            "https://graph.microsoft.com/v1.0/me/drive/items/folder:/c_opaque.mnv:/content",
            "token",
            ciphertext,
            "application/octet-stream"
        )

        assertEquals(201, response.status)
        assertEquals(2, calls.size)
        assertEquals(calls[0].first, calls[1].first)
        assertEquals(calls[0].second, calls[1].second)
        assertArrayEquals(ciphertext, calls[0].third!!)
        assertArrayEquals(ciphertext, calls[1].third!!)
    }

    @Test
    fun retriesPutAfterAmbiguousIoFailure() = runBlocking {
        var calls = 0
        val delegate = GraphHttpClient { _, _, _, _, _ ->
            calls++
            if (calls == 1) throw IOException("connection reset after request")
            GraphHttpResponse(200, byteArrayOf())
        }
        val client = RetryingGraphHttpClient(delegate, maxAttempts = 3, initialBackoffMillis = 0)

        val response = client.execute(
            "PUT",
            "https://graph.microsoft.com/v1.0/me/drive/items/folder:/m_opaque.mnv:/content",
            "token",
            byteArrayOf(1, 2, 3),
            "application/octet-stream"
        )

        assertEquals(200, response.status)
        assertEquals(2, calls)
    }

    @Test
    fun doesNotRetryNonIdempotentPost() = runBlocking {
        var calls = 0
        val delegate = GraphHttpClient { _, _, _, _, _ ->
            calls++
            GraphHttpResponse(503, byteArrayOf())
        }
        val client = RetryingGraphHttpClient(delegate, maxAttempts = 3, initialBackoffMillis = 0)

        val response = client.execute(
            "POST",
            "https://graph.microsoft.com/v1.0/me/drive/root/children",
            "token",
            byteArrayOf(1),
            "application/json"
        )

        assertEquals(503, response.status)
        assertEquals(1, calls)
    }
}
