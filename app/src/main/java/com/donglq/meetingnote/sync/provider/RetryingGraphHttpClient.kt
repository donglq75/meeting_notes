package com.donglq.meetingnote.sync.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Retries only idempotent Graph operations.
 *
 * PUT is safe here because Vault uploads address a newly generated opaque object ID
 * and every retry sends the exact same ciphertext to the same /content URL. A lost
 * response after Graph committed the file therefore cannot create a second object.
 * POST and DELETE are deliberately excluded because their completion can be ambiguous.
 */
internal class RetryingGraphHttpClient(
    private val delegate: GraphHttpClient,
    private val maxAttempts: Int = 3,
    private val initialBackoffMillis: Long = 500L
) : GraphHttpClient {
    init {
        require(maxAttempts in 1..5)
        require(initialBackoffMillis >= 0L)
    }

    override suspend fun execute(
        method: String,
        url: String,
        bearerToken: String,
        body: ByteArray?,
        contentType: String
    ): GraphHttpResponse {
        val retryableMethod = method.equals("GET", ignoreCase = true) ||
            method.equals("PUT", ignoreCase = true)
        val attempts = if (retryableMethod) maxAttempts else 1
        var lastFailure: IOException? = null

        for (attempt in 0 until attempts) {
            try {
                val response = delegate.execute(method, url, bearerToken, body, contentType)
                val retryableStatus = response.status == 408 ||
                    response.status == 429 ||
                    response.status in 500..599
                if (!retryableStatus || attempt + 1 >= attempts) return response
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IOException) {
                lastFailure = failure
                if (attempt + 1 >= attempts) throw failure
            }

            delay(initialBackoffMillis * (1L shl attempt))
        }

        throw lastFailure ?: IOException("Microsoft Graph request failed after retries.")
    }
}
