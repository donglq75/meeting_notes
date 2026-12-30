package com.donglq.meetingnote.asr

import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reconciles window-local speaker IDs using a small bank of representative
 * embeddings per person. Keeping several voice samples avoids letting one
 * unusually loud/quiet utterance move the whole identity centroid.
 */
internal class LongMeetingSpeakerReconciler(
    private val threshold: Float = 0.64f,
    private val minimumMargin: Float = 0.06f
) {
    private data class SpeakerProfile(
        val id: String,
        val prototypes: List<List<Float>>,
        val samples: Int
    )

    private val profiles = mutableListOf<SpeakerProfile>()
    private var nextSpeakerNumber = 0
    private var assignmentCount = 0
    private var matchedAssignmentCount = 0
    private var newIdentityCount = 0
    private var assignmentsWithoutEmbeddings = 0
    private var profileCreationCount = 0
    private val scoreBands = linkedMapOf("noProfile" to 0, "ge70" to 0, "64_69" to 0, "58_63" to 0, "54_57" to 0, "48_53" to 0, "lt48" to 0)
    private val experimentCounts = linkedMapOf<String, Int>()

    /**
     * Shadow-runs the former top-two average policy alongside the strongest
     * single-sample policy. Production now uses the latter with a stricter
     * threshold and margin; these counters make the difference observable.
     */
    fun experimentSummary(): String {
        val keys = listOf(
            "top2_t48", "top2_t54", "top2_t58", "top2_t64", "top2_t70",
            "best_t48", "best_t54", "best_t58", "best_t64", "best_t70"
        )
        return buildString {
            append("assignments=").append(assignmentCount)
            append(";production=best_sample_t").append((threshold * 100).toInt())
                .append("_m").append((minimumMargin * 100).toInt())
            append(";matched=").append(matchedAssignmentCount)
            append(";newIdentity=").append(newIdentityCount)
            append(";newProfiles=").append(profileCreationCount)
            append(";noEmbedding=").append(assignmentsWithoutEmbeddings)
            append(";profiles=").append(profiles.size)
            scoreBands.forEach { (key, value) -> append(";score_").append(key).append("=").append(value) }
            keys.forEach { key ->
                append(";").append(key).append("=")
                    .append(experimentCounts[key] ?: 0)
            }
        }
    }

    fun exportState(): JSONObject {
        val savedProfiles = JSONArray()
        profiles.forEach { profile ->
            val prototypes = JSONArray()
            profile.prototypes.forEach { prototype ->
                val vector = JSONArray()
                prototype.forEach(vector::put)
                prototypes.put(vector)
            }
            savedProfiles.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("prototypes", prototypes)
                    .put("samples", profile.samples)
            )
        }
        return JSONObject()
            .put("nextSpeakerNumber", nextSpeakerNumber)
            .put("profiles", savedProfiles)
    }

    fun restoreState(state: JSONObject) {
        profiles.clear()
        nextSpeakerNumber = state.optInt("nextSpeakerNumber", 0).coerceAtLeast(0)
        val savedProfiles = state.optJSONArray("profiles") ?: JSONArray()
        for (index in 0 until savedProfiles.length()) {
            val item = savedProfiles.optJSONObject(index) ?: continue
            val savedPrototypes = item.optJSONArray("prototypes") ?: continue
            val prototypes = mutableListOf<List<Float>>()
            for (prototypeIndex in 0 until savedPrototypes.length()) {
                val values = savedPrototypes.optJSONArray(prototypeIndex) ?: continue
                val vector = ArrayList<Float>(values.length())
                var valid = true
                for (valueIndex in 0 until values.length()) {
                    val value = values.optDouble(valueIndex, Double.NaN)
                    if (!value.isFinite()) {
                        valid = false
                        break
                    }
                    vector += value.toFloat()
                }
                if (valid && vector.size >= 64) normalize(vector)?.let(prototypes::add)
            }
            val id = item.optString("id")
            if (id.isNotBlank() && prototypes.isNotEmpty()) {
                profiles += SpeakerProfile(id, prototypes.takeLast(MAX_PROTOTYPES), item.optInt("samples", 0).coerceAtLeast(0))
            }
        }
        val highestNumber = profiles.mapNotNull { it.id.removePrefix("speaker-").toIntOrNull() }.maxOrNull()
        if (highestNumber != null) nextSpeakerNumber = maxOf(nextSpeakerNumber, highestNumber + 1)
    }

    /** Retained for callers; local diarizer clusters may legitimately share one global identity. */
    fun beginWindow() = Unit

    fun assign(localSpeakerId: Int, embeddings: List<List<Float>>): String {
        require(localSpeakerId >= 0)
        val usable = embeddings.mapNotNull(::normalize).filter { it.size >= 64 }.distinct()

        // A local cluster can contain two different speaking styles. Averaging
        // its two candidate scores penalizes a good match when one sample is
        // atypical (distance, volume, emotion, or a short interruption). Compare
        // each candidate independently against the profile's strongest prototype.
        // A stricter threshold + runner-up margin protects against false merges.
        val singleSampleRanked = if (usable.isEmpty()) emptyList() else profiles.map { profile ->
            profile to (usable.maxOfOrNull { candidate ->
                profile.prototypes.maxOfOrNull { cosineSimilarity(it, candidate) } ?: -1f
            } ?: -1f)
        }.sortedByDescending { it.second }

        val topTwoRanked = if (usable.isEmpty()) emptyList() else profiles.map { profile ->
            val sampleScores = usable.map { candidate ->
                profile.prototypes.maxOfOrNull { cosineSimilarity(it, candidate) } ?: -1f
            }.sortedDescending()
            profile to sampleScores.take(minOf(2, sampleScores.size)).average().toFloat()
        }.sortedByDescending { it.second }

        assignmentCount++
        if (usable.isEmpty()) {
            assignmentsWithoutEmbeddings++
        } else {
            val score = singleSampleRanked.firstOrNull()?.second ?: -1f
            val band = when {
                singleSampleRanked.isEmpty() -> "noProfile"
                score >= 0.70f -> "ge70"
                score >= 0.64f -> "64_69"
                score >= 0.58f -> "58_63"
                score >= 0.54f -> "54_57"
                score >= 0.48f -> "48_53"
                else -> "lt48"
            }
            scoreBands[band] = (scoreBands[band] ?: 0) + 1
        }
        listOf(0.48f, 0.54f, 0.58f, 0.64f, 0.70f).forEach { experimentThreshold ->
            val suffix = (experimentThreshold * 100).toInt().toString()
            val topTwoBest = topTwoRanked.firstOrNull()
            val topTwoSecond = topTwoRanked.getOrNull(1)?.second
            if (topTwoBest != null && topTwoBest.second >= experimentThreshold &&
                (topTwoSecond == null || topTwoBest.second - topTwoSecond >= minimumMargin)
            ) {
                val key = "top2_t$suffix"
                experimentCounts[key] = (experimentCounts[key] ?: 0) + 1
            }
            val singleBest = singleSampleRanked.firstOrNull()
            val singleSecond = singleSampleRanked.getOrNull(1)?.second
            if (singleBest != null && singleBest.second >= experimentThreshold &&
                (singleSecond == null || singleBest.second - singleSecond >= minimumMargin)
            ) {
                val key = "best_t$suffix"
                experimentCounts[key] = (experimentCounts[key] ?: 0) + 1
            }
        }

        val best = singleSampleRanked.firstOrNull()
        val secondScore = singleSampleRanked.getOrNull(1)?.second
        val matched = best?.first?.takeIf {
            best.second >= threshold &&
                (secondScore == null || best.second - secondScore >= minimumMargin)
        }

        val selected = if (matched != null) {
            matchedAssignmentCount++
            val additions = usable.filter { candidate ->
                matched.prototypes.none { cosineSimilarity(it, candidate) >= PROTOTYPE_DUPLICATE_THRESHOLD }
            }
            val updated = (matched.prototypes + additions).takeLast(MAX_PROTOTYPES)
            profiles[profiles.indexOfFirst { it.id == matched.id }] =
                matched.copy(prototypes = updated, samples = matched.samples + usable.size)
            matched.id
        } else {
            newIdentityCount++
            "speaker-${nextSpeakerNumber++}".also { id ->
                if (usable.isNotEmpty()) {
                    profiles += SpeakerProfile(id, usable.take(MAX_PROTOTYPES), usable.size)
                    profileCreationCount++
                }
            }
        }
        return selected
    }

    private fun normalize(vector: List<Float>): List<Float>? {
        if (vector.isEmpty() || vector.any { !it.isFinite() }) return null
        val norm = sqrt(vector.sumOf { it.toDouble() * it.toDouble() })
        if (norm <= 1e-8) return null
        return vector.map { (it / norm).toFloat() }
    }

    private fun cosineSimilarity(first: List<Float>, second: List<Float>): Float {
        if (first.isEmpty() || first.size != second.size) return -1f
        var dot = 0.0
        var firstNorm = 0.0
        var secondNorm = 0.0
        first.indices.forEach { index ->
            val a = first[index].toDouble()
            val b = second[index].toDouble()
            dot += a * b
            firstNorm += a * a
            secondNorm += b * b
        }
        if (firstNorm <= 0.0 || secondNorm <= 0.0) return -1f
        return (dot / (sqrt(firstNorm) * sqrt(secondNorm))).toFloat().coerceIn(-1f, 1f)
    }

    private companion object {
        const val MAX_PROTOTYPES = 6
        const val PROTOTYPE_DUPLICATE_THRESHOLD = 0.995f
    }
}
