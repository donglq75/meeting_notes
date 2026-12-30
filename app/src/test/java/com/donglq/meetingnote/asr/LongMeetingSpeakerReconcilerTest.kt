package com.donglq.meetingnote.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LongMeetingSpeakerReconcilerTest {
    private fun vector(first: Float, second: Float): List<Float> =
        List(64) { index -> when (index) { 0 -> first; 1 -> second; else -> 0f } }

    @Test
    fun sameVoiceCanBeMatchedAcrossWindows() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, listOf(vector(1f, 0f), vector(0.99f, 0.01f)))
        reconciler.beginWindow()
        val second = reconciler.assign(0, listOf(vector(0.99f, 0.02f), vector(1f, 0.01f)))
        assertEquals(first, second)
    }

    @Test
    fun differentVoicesRemainSeparateAcrossWindows() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, listOf(vector(1f, 0f), vector(0.99f, 0.01f)))
        reconciler.beginWindow()
        val second = reconciler.assign(0, listOf(vector(0f, 1f), vector(0.01f, 0.99f)))
        assertNotEquals(first, second)
    }

    @Test
    fun twoLocalSpeakerClustersForSameVoiceInOneWindowReuseIdentity() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, listOf(vector(1f, 0f), vector(0.99f, 0.01f)))
        val second = reconciler.assign(1, listOf(vector(0.999f, 0.001f), vector(1f, 0f)))
        assertEquals(first, second)
    }

    @Test
    fun differentVoicesInOneWindowRemainSeparate() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, listOf(vector(1f, 0f), vector(0.99f, 0.01f)))
        val second = reconciler.assign(1, listOf(vector(0f, 1f), vector(0.01f, 0.99f)))
        assertNotEquals(first, second)
    }

    @Test
    fun checkpointRestoresAllSpeakerPrototypesAndSpeakerNumber() {
        val original = LongMeetingSpeakerReconciler()
        original.beginWindow()
        val first = original.assign(0, listOf(vector(1f, 0f)))
        original.beginWindow()
        original.assign(0, listOf(vector(0.8f, 0.6f)))
        val snapshot = original.exportState()

        val restored = LongMeetingSpeakerReconciler()
        restored.restoreState(snapshot)
        restored.beginWindow()
        val matchedByEarlierVoice = restored.assign(0, listOf(vector(1f, 0f)))
        val distinct = restored.assign(1, listOf(vector(0f, -1f)))

        assertEquals(first, matchedByEarlierVoice)
        assertNotEquals(first, distinct)
    }

    @Test
    fun moderateMicrophoneOrSpeakingStyleShiftStillMatchesSameSpeaker() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, listOf(vector(1f, 0f)))
        reconciler.beginWindow()
        // Cosine similarity is about 0.65: below the old 0.70 hard cutoff,
        // but within the more realistic operating range of this embedding model.
        val shifted = reconciler.assign(0, listOf(vector(0.65f, 0.76f)))
        assertEquals(first, shifted)
    }

    @Test
    fun weakSingleSampleSimilarityDoesNotMergeSpeakerProfiles() {
        val reconciler = LongMeetingSpeakerReconciler()
        val first = reconciler.assign(0, listOf(vector(1f, 0f)))
        // Cosine similarity 0.60 is intentionally below the stricter 0.64
        // production threshold, even though it would pass the previous 0.58.
        val weaklySimilar = reconciler.assign(1, listOf(vector(0.6f, 0.8f)))
        assertNotEquals(first, weaklySimilar)
    }

    @Test
    fun missingEmbeddingsNeverForceAMatch() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, emptyList())
        reconciler.beginWindow()
        val second = reconciler.assign(0, emptyList())
        assertNotEquals(first, second)
    }

    @Test
    fun multipleVoiceSamplesAllowStyleVariationWithoutCreatingNewIdentity() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, listOf(vector(1f, 0f), vector(0.8f, 0.6f)))
        reconciler.beginWindow()
        val matched = reconciler.assign(0, listOf(vector(0.81f, 0.59f)))
        assertEquals(first, matched)
    }
    @Test
    fun shadowMatcherExperimentsAreLoggedWithoutChangingAssignments() {
        val reconciler = LongMeetingSpeakerReconciler()
        val first = reconciler.assign(0, listOf(vector(1f, 0f)))
        val second = reconciler.assign(1, listOf(vector(0.99f, 0.01f)))

        assertEquals(first, second)
        val summary = reconciler.experimentSummary()
        assertTrue(summary.contains("assignments=2"))
        assertTrue(summary.contains("top2_t70=1"))
        assertTrue(summary.contains("best_t70=1"))
    }

    @Test
    fun shadowMatcherDoesNotSuggestMergingOrthogonalVoices() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.assign(0, listOf(vector(1f, 0f)))
        reconciler.assign(1, listOf(vector(0f, 1f)))

        val summary = reconciler.experimentSummary()
        assertTrue(summary.contains("top2_t48=0"))
        assertTrue(summary.contains("best_t48=0"))
    }

    @Test
    fun summarySeparatesSuccessfulMatchesNewIdentitiesAndMissingEmbeddings() {
        val reconciler = LongMeetingSpeakerReconciler()
        val first = reconciler.assign(0, listOf(vector(1f, 0f)))
        val matched = reconciler.assign(1, listOf(vector(0.99f, 0.01f)))
        val withoutEmbedding = reconciler.assign(2, emptyList())

        assertEquals(first, matched)
        assertNotEquals(first, withoutEmbedding)
        val summary = reconciler.experimentSummary()
        assertTrue(summary.contains("matched=1"))
        assertTrue(summary.contains("newIdentity=2"))
        assertTrue(summary.contains("newProfiles=1"))
        assertTrue(summary.contains("noEmbedding=1"))
        assertTrue(summary.contains("profiles=1"))
    }

}
