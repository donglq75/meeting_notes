package com.donglq.meetingnote.sync.model

/**
 * An already-encrypted vault object ready for transport.
 * The ID is random/opaque and must not encode meeting information.
 */
data class EncryptedSyncObject(
    val objectId: String,
    val ciphertext: ByteArray,
    val contentType: String = "application/octet-stream",
    val localVersion: Long
) {
    init {
        require(objectId.isNotBlank()) { "Object ID không được để trống." }
        require(objectId.length <= 128) { "Object ID quá dài." }
        require(ciphertext.isNotEmpty()) { "Không thể đồng bộ object rỗng." }
        require(localVersion >= 0) { "Local version không hợp lệ." }
    }
}
