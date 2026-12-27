package com.donglq.meetingnote.sync.engine

import com.donglq.meetingnote.sync.model.EncryptedSyncObject
import com.donglq.meetingnote.sync.provider.CloudStorageProvider
import com.donglq.meetingnote.sync.provider.RemoteObject

/**
 * Minimal transport coordinator. Encryption and serialization happen before
 * this class is called. This class deliberately has no access to vault keys.
 *
 * Resumable/chunked audio upload and conflict reconciliation are added in
 * later phases; this coordinator is for bounded encrypted objects only.
 */
class EncryptedUploadCoordinator(
    private val provider: CloudStorageProvider
) {
    suspend fun upload(item: EncryptedSyncObject): RemoteObject {
        return provider.uploadObject(
            objectId = item.objectId,
            ciphertext = item.ciphertext,
            contentType = item.contentType
        )
    }

    suspend fun downloadCiphertext(objectId: String): ByteArray {
        require(objectId.isNotBlank()) { "Object ID không hợp lệ." }
        return provider.downloadObject(objectId)
    }
}
