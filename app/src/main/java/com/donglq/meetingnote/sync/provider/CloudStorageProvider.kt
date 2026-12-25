package com.donglq.meetingnote.sync.provider

/**
 * Transport-only contract for cloud providers.
 *
 * Implementations must receive opaque object IDs and ciphertext only.
 * They must never receive a vault key, Recovery Key, plaintext transcript,
 * meeting title, or original user filename.
 */
interface CloudStorageProvider {
    val providerId: String

    suspend fun listObjects(
        continuationToken: String? = null
    ): ObjectPage

    suspend fun uploadObject(
        objectId: String,
        ciphertext: ByteArray,
        contentType: String = "application/octet-stream"
    ): RemoteObject

    suspend fun downloadObject(objectId: String): ByteArray

    suspend fun deleteObject(objectId: String)

    suspend fun close()
}

data class RemoteObject(
    val objectId: String,
    val revision: String?,
    val sizeBytes: Long,
    val modifiedAtEpochMillis: Long?,
    /** Microsoft Graph driveItem ID, used to apply delta deletion facets even when name is omitted. */
    val graphItemId: String? = null
)

data class ObjectPage(
    val objects: List<RemoteObject>,
    val continuationToken: String?
)
