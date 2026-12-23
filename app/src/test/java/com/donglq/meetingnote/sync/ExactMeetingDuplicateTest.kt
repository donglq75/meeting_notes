package com.donglq.meetingnote.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExactMeetingDuplicateTest {
    @Test
    fun sameTitleAndCompleteContentProduceSameDuplicateKey() {
        assertEquals(
            exactMeetingDuplicateKey("Họp dự án A", "abc123"),
            exactMeetingDuplicateKey("Họp dự án A", "ABC123")
        )
    }

    @Test
    fun differentTitleIsNotConsideredDuplicateEvenWhenContentMatches() {
        assertNotEquals(
            exactMeetingDuplicateKey("Họp dự án A", "abc123"),
            exactMeetingDuplicateKey("Họp dự án B", "abc123")
        )
    }

    @Test
    fun differentContentIsNotConsideredDuplicateEvenWhenTitleMatches() {
        assertNotEquals(
            exactMeetingDuplicateKey("Họp dự án A", "abc123"),
            exactMeetingDuplicateKey("Họp dự án A", "def456")
        )
    }

    @Test
    fun missingContentFingerprintCannotIdentifyDuplicate() {
        assertNull(exactMeetingDuplicateKey("Họp dự án A", ""))
    }
}
