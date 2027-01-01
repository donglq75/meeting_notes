package com.donglq.meetingnote.sync

/**
 * Shared arithmetic for the Vault's indexed audio chunks.
 *
 * Use subtraction-based round-up and Long offsets so valid large recordings
 * cannot wrap during chunk-count or final-chunk calculations.
 */
internal fun vaultChunkCount(audioLength: Long, chunkBytes: Int): Int {
    require(audioLength > 0L) { "Audio length must be positive." }
    require(chunkBytes > 0) { "Chunk size must be positive." }
    val count = (audioLength - 1L) / chunkBytes.toLong() + 1L
    require(count <= Int.MAX_VALUE.toLong()) { "Too many audio chunks." }
    return count.toInt()
}

internal fun vaultChunkOffset(index: Int, chunkBytes: Int): Long {
    require(index >= 0) { "Chunk index must not be negative." }
    require(chunkBytes > 0) { "Chunk size must be positive." }
    return index.toLong() * chunkBytes.toLong()
}

internal fun vaultChunkLength(audioLength: Long, index: Int, chunkBytes: Int): Int {
    require(audioLength > 0L) { "Audio length must be positive." }
    val offset = vaultChunkOffset(index, chunkBytes)
    require(offset < audioLength) { "Chunk index is outside the audio." }
    return minOf(chunkBytes.toLong(), audioLength - offset).toInt()
}
