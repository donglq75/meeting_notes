package com.donglq.meetingnote.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
    fun nonOverlappingFragmentsOfSameVoiceCanShareIdentityWithinWindow() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, listOf(vector(1f, 0f)))
        reconciler.beginWindow()
        val firstFragment = reconciler.assign(
            0, listOf(vector(1f, 0f)), listOf(0L to 2_000L)
        )
        val secondFragment = reconciler.assign(
            1, listOf(vector(0.999f, 0.001f)), listOf(3_000L to 5_000L)
        )

        assertEquals(first, firstFragment)
        assertEquals(first, secondFragment)
    }

    @Test
    fun overlappingLocalSpeakersCannotShareIdentityWithinWindow() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val first = reconciler.assign(0, listOf(vector(1f, 0f)))
        reconciler.beginWindow()
        val firstTurn = reconciler.assign(
            0, listOf(vector(1f, 0f)), listOf(0L to 4_000L)
        )
        val overlappingTurn = reconciler.assign(
            1, listOf(vector(0.999f, 0.001f)), listOf(3_000L to 5_000L)
        )

        assertEquals(first, firstTurn)
        assertNotEquals(first, overlappingTurn)
    }

    @Test
    fun checkpointRestoresCentroidsAndSpeakerNumber() {
        val original = LongMeetingSpeakerReconciler()
        original.beginWindow()
        val first = original.assign(0, listOf(vector(1f, 0f), vector(0.99f, 0.01f)))
        val snapshot = original.exportState()

        val restored = LongMeetingSpeakerReconciler()
        restored.restoreState(snapshot)
        restored.beginWindow()
        val matched = restored.assign(0, listOf(vector(0.99f, 0.02f), vector(1f, 0.01f)))
        val distinct = restored.assign(1, listOf(vector(0f, 1f), vector(0.01f, 0.99f)))

        assertEquals(first, matched)
        assertNotEquals(first, distinct)
        assertEquals("speaker-1", distinct)
    }

    @Test
    fun centroidUsesBoundedHistoryWhenUpdatingMatchedSpeaker() {
        val reconciler = LongMeetingSpeakerReconciler()
        repeat(5) {
            reconciler.beginWindow()
            reconciler.assign(0, listOf(vector(1f, 0f)))
        }
        reconciler.beginWindow()
        reconciler.assign(0, listOf(vector(0.8f, 0.6f)))

        val centroid = reconciler.exportState()
            .getJSONArray("centroids")
            .getJSONObject(0)
            .getJSONArray("vector")

        assert(centroid.getDouble(0) > 0.98)
        assert(centroid.getDouble(1) < 0.2)
    }

    @Test
    fun centroidUpdatesAgainInEachNewWindow() {
        val reconciler = LongMeetingSpeakerReconciler()
        reconciler.beginWindow()
        val speaker = reconciler.assign(0, listOf(vector(1f, 0f)))

        reconciler.beginWindow()
        val firstMatch = reconciler.assign(0, listOf(vector(0.8f, 0.6f)))
        assertEquals(speaker, firstMatch)
        val afterFirstWindow = reconciler.exportState()
            .getJSONArray("centroids").getJSONObject(0).getJSONArray("vector")
            .getDouble(1)

        // A second fragment of the same speaker in this window must not
        // update the centroid a second time.
        reconciler.assign(1, listOf(vector(0.8f, 0.6f)), listOf(5_000L to 7_000L))
        val afterSecondFragment = reconciler.exportState()
            .getJSONArray("centroids").getJSONObject(0).getJSONArray("vector")
            .getDouble(1)
        assertEquals(afterFirstWindow, afterSecondFragment, 1e-6)

        // The next window must be allowed to adapt the same global speaker again.
        reconciler.beginWindow()
        val nextWindowMatch = reconciler.assign(0, listOf(vector(0.6f, 0.8f)))
        assertEquals(speaker, nextWindowMatch)
        val afterNextWindow = reconciler.exportState()
            .getJSONArray("centroids").getJSONObject(0).getJSONArray("vector")
            .getDouble(1)
        assert(afterNextWindow > afterSecondFragment)
    }

    @Test
    fun restoredCentroidIsNormalizedBeforeDotProductMatching() {
        val snapshot = org.json.JSONObject()
            .put("nextSpeakerNumber", 1)
            .put("centroids", org.json.JSONArray().put(
                org.json.JSONObject()
                    .put("id", "speaker-0")
                    .put("vector", org.json.JSONArray().put(0.08).put(0.06)
                        .also { values -> repeat(62) { values.put(0.0) } })
                    .put("samples", 1)
            ))

        val restored = LongMeetingSpeakerReconciler()
        restored.restoreState(snapshot)
        restored.beginWindow()
        val matched = restored.assign(0, listOf(vector(0.8f, 0.6f)))

        assertEquals("speaker-0", matched)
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
}
