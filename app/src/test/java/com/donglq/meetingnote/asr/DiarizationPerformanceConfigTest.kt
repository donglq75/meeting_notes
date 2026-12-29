package com.donglq.meetingnote.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class DiarizationPerformanceConfigTest {
    @Test
    fun shortMeetingsKeepHighOverlapForAccuracy() {
        assertEquals(0.10f, windowShiftRatioForDuration(9L * 60L * 1000L), 0f)
    }

    @Test
    fun longMeetingsUseFasterSegmentationStride() {
        assertEquals(0.30f, windowShiftRatioForDuration(40L * 60L * 1000L), 0f)
    }

    @Test
    fun tenMinuteBoundaryUsesLongMeetingConfiguration() {
        assertEquals(0.30f, windowShiftRatioForDuration(10L * 60L * 1000L), 0f)
    }
}
