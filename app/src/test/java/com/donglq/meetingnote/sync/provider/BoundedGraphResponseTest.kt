package com.donglq.meetingnote.sync.provider

import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class BoundedGraphResponseTest {
    @Test
    fun acceptsResponseExactlyAtLimit() {
        val expected = ByteArray(32_768) { (it * 13).toByte() }

        val actual = readBoundedGraphResponse(ByteArrayInputStream(expected), expected.size)

        assertArrayEquals(expected, actual)
    }

    @Test(expected = IOException::class)
    fun rejectsResponseOneByteOverLimit() {
        readBoundedGraphResponse(ByteArrayInputStream(byteArrayOf(1, 2, 3)), 2)
    }

    @Test(expected = IOException::class)
    fun rejectsDeclaredContentLengthAboveLimitBeforeReadingBody() {
        validateGraphResponseLength(8_001L, 8_000)
    }

    @Test
    fun acceptsUnknownOrExactDeclaredContentLength() {
        validateGraphResponseLength(-1L, 8_000)
        validateGraphResponseLength(8_000L, 8_000)
    }

    @Test
    fun zeroLengthReadsStillMakeProgressWithoutLosingBytes() {
        val expected = ByteArray(40_000) { (it xor 0x6d).toByte() }
        var returnZero = true
        val unusual = object : FilterInputStream(ByteArrayInputStream(expected)) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (returnZero) {
                    returnZero = false
                    return 0
                }
                returnZero = true
                return super.read(buffer, offset, length)
            }
        }

        val actual = readBoundedGraphResponse(unusual, expected.size)

        assertArrayEquals(expected, actual)
    }
}
