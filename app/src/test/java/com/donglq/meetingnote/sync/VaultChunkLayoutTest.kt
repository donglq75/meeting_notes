package com.donglq.meetingnote.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultChunkLayoutTest {
    @Test
    fun finalChunkAtIntMaxBoundaryKeepsPositiveLengthAndNonOverflowingOffset() {
        val audioLength = Int.MAX_VALUE.toLong()
        val chunkBytes = 2 * 1024 * 1024

        val count = vaultChunkCount(audioLength, chunkBytes)
        val finalIndex = count - 1
        val finalOffset = vaultChunkOffset(finalIndex, chunkBytes)
        val finalLength = vaultChunkLength(audioLength, finalIndex, chunkBytes)

        assertEquals(1024, count)
        assertTrue(finalOffset > 0L)
        assertEquals(audioLength, finalOffset + finalLength)
        assertTrue(finalLength in 1..chunkBytes)
    }

    @Test
    fun chunkCountRoundUpDoesNotOverflowLongAddition() {
        // The subtraction-based formula can calculate this safely even though
        // the conventional (length + chunkSize - 1) expression would overflow.
        assertEquals(
            Int.MAX_VALUE,
            vaultChunkCount(Long.MAX_VALUE, Int.MAX_VALUE)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsChunkCountsThatCannotBeRepresentedByManifestIndex() {
        vaultChunkCount(Long.MAX_VALUE, 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsChunkOffsetBeyondAudioLength() {
        vaultChunkLength(100L, 1, 64)
    }
}
