package com.donglq.meetingnote.sync.engine

import com.donglq.meetingnote.sync.model.EncryptedSyncObject
import com.donglq.meetingnote.sync.provider.CloudStorageProvider
import com.donglq.meetingnote.sync.provider.ObjectPage
import com.donglq.meetingnote.sync.provider.RemoteObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class EncryptedUploadCoordinatorTest {
    private class FakeProvider : CloudStorageProvider {
        override val providerId = "fake"
        var uploadedId: String? = null
        var uploadedBytes: ByteArray? = null

        override suspend fun listObjects(continuationToken: String?) = ObjectPage(emptyList(), null)

        override suspend fun uploadObject(
            objectId: String,
            ciphertext: ByteArray,
            contentType: String
        ): RemoteObject {
            uploadedId = objectId
            uploadedBytes = ciphertext.copyOf()
            return RemoteObject(objectId, "rev-1", ciphertext.size.toLong(), null)
        }

        override suspend fun downloadObject(objectId: String): ByteArray =
            uploadedBytes?.copyOf() ?: error("missing")

        override suspend fun deleteObject(objectId: String) = Unit
        override suspend fun close() = Unit
    }

    @Test fun coordinatorPassesOpaqueIdAndCiphertextWithoutTransformingIt() = runBlocking {
        val provider = FakeProvider()
        val coordinator = EncryptedUploadCoordinator(provider)
        val encryptedBytes = byteArrayOf(0x4d, 0x4e, 0x01, 0x02)
        val item = EncryptedSyncObject("opaque-uuid-123", encryptedBytes, localVersion = 1)

        val result = coordinator.upload(item)

        assertEquals("opaque-uuid-123", provider.uploadedId)
        assertArrayEquals(encryptedBytes, provider.uploadedBytes)
        assertEquals("opaque-uuid-123", result.objectId)
    }
}
