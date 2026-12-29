package com.donglq.meetingnote.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SpeakerProfileStoreTest {
    @Test
    fun cosineSimilarityIsOneForIdenticalVectors() {
        assertEquals(
            1f,
            SpeakerProfileStore.cosineSimilarity(listOf(1f, 0f, 0f), listOf(1f, 0f, 0f)),
            0.0001f
        )
    }

    @Test
    fun rejectsDifferentVectorDimensions() {
        assertEquals(
            -1f,
            SpeakerProfileStore.cosineSimilarity(listOf(1f, 0f), listOf(1f)),
            0f
        )
    }

    @Test
    fun profileNeedsTwoConfirmedSamplesBeforeMatching() {
        val untrained = SpeakerProfileStore.Profile("daughter", listOf(listOf(1f, 0f, 0f)))
        assertNull(SpeakerProfileStore.bestMatch(listOf(1f, 0f, 0f), listOf(untrained), 0.7f))
    }


    @Test
    fun doesNotGuessWhenTwoProfilesAreEquallyClose() {
        val first = SpeakerProfileStore.Profile(
            "first",
            listOf(listOf(1f, 0.01f, 0f), listOf(0.99f, 0.02f, 0f))
        )
        val second = SpeakerProfileStore.Profile(
            "second",
            listOf(listOf(1f, -0.01f, 0f), listOf(0.99f, -0.02f, 0f))
        )

        assertNull(SpeakerProfileStore.bestMatch(listOf(1f, 0f, 0f), listOf(first, second), 0.78f))
    }

    @Test
    fun matchesClosestProfileOnlyWhenThresholdIsMet() {
        val matching = SpeakerProfileStore.Profile(
            "daughter",
            listOf(listOf(1f, 0f, 0f), listOf(0.99f, 0.01f, 0f))
        )
        val other = SpeakerProfileStore.Profile(
            "other",
            listOf(listOf(0f, 1f, 0f), listOf(0.01f, 0.99f, 0f))
        )

        assertSame(matching, SpeakerProfileStore.bestMatch(listOf(1f, 0f, 0f), listOf(other, matching), 0.78f))
        assertNull(SpeakerProfileStore.bestMatch(listOf(1f, 0f, 0f), listOf(other), 0.78f))
    }
}
