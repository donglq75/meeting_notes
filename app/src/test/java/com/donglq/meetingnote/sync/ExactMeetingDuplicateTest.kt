package com.donglq.meetingnote.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExactMeetingDuplicateTest {
    @Test
    fun sameTitleAndNoteContentProduceSameDuplicateKeyRegardlessOfAudio() {
        assertEquals(
            exactMeetingDuplicateKey("Họp dự án A", "Chốt tiến độ", ""),
            exactMeetingDuplicateKey("Họp dự án A", "Chốt tiến độ", "")
        )
    }

    @Test
    fun differentTitleIsNotConsideredDuplicateEvenWhenContentMatches() {
        assertNotEquals(
            exactMeetingDuplicateKey("Họp dự án A", "Chốt tiến độ", ""),
            exactMeetingDuplicateKey("Họp dự án B", "Chốt tiến độ", "")
        )
    }

    @Test
    fun differentImportantContentIsNotConsideredDuplicateEvenWhenTitleMatches() {
        assertNotEquals(
            exactMeetingDuplicateKey("Họp dự án A", "Chốt tiến độ", ""),
            exactMeetingDuplicateKey("Họp dự án A", "Lùi tiến độ", "")
        )
    }

    @Test
    fun differentHashtagsAreNotConsideredDuplicateWhenTitleAndImportantContentMatch() {
        assertNotEquals(
            exactMeetingDuplicateKey("Họp dự án A", "Chốt tiến độ", "#TienDo"),
            exactMeetingDuplicateKey("Họp dự án A", "Chốt tiến độ", "#ChiPhi")
        )
    }

    @Test
    fun sameHashtagsProduceSameDuplicateKey() {
        assertEquals(
            exactMeetingDuplicateKey("Họp dự án A", "Chốt tiến độ", "#TienDo #ChiPhi"),
            exactMeetingDuplicateKey("Họp dự án A", "Chốt tiến độ", "#TienDo #ChiPhi")
        )
    }

    @Test
    fun emptyImportantContentCannotIdentifyDuplicate() {
        assertNull(exactMeetingDuplicateKey("Họp dự án A", "   ", ""))
    }

    @Test
    fun generatedRestorePrefixDoesNotChangeFallbackTitle() {
        assertEquals(
            stableMeetingNoteTitle("", "meeting_20261222.m4a"),
            stableMeetingNoteTitle("", "Restored_12ab34cd_meeting_20261222.m4a")
        )
    }

    @Test
    fun explicitUserTitleIsNeverRewritten() {
        assertEquals(
            "Restored_12ab34cd_title",
            stableMeetingNoteTitle("Restored_12ab34cd_title", "meeting.m4a")
        )
    }
}
