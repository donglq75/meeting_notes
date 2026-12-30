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
    private val threshold: Float = 0.58f,
    private val minimumMargin: Float = 0.04f
) {
    private data class SpeakerProfile(
        val id: String,
        val prototypes: List<List<Float>>,
        val samples: Int
    )

    private val profiles = mutableListOf<SpeakerProfile>()
    private var nextSpeakerNumber = 0
    private var assignmentCount = 0
    private val experimentCounts = linkedMapOf<String, Int>()

    /**
     * Shadow-runs alternative match policies without changing the production assignment. (Build 1258 experiment.)
     * This lets real meeting audio tell us whether false splits come from the threshold
     * or from averaging multiple utterance embeddings.
     */
    fun experimentSummary(): String {
        val keys = listOf(
            "top2_t48", "top2_t54", "top2_t58", "top2_t64", "top2_t70",
            "best_t48", "best_t54", "best_t58", "best_t64", "best_t70"
        )
        return buildString {
            append("assignments=").append(assignmentCount)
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
        val ranked = if (usable.isEmpty()) emptyList() else profiles
            .asSequence()
            .map { profile ->
                // Match against the closest known voice sample, not a single
                // centroid that can drift as speaking style changes.
                // A single unusually clean/noisy utterance must not decide identity.
                // Score the two strongest independent samples and average them;
                // this is less brittle than the previous best-of-all maximum.
                val sampleScores = usable.map { candidate ->
                    profile.prototypes.maxOfOrNull { cosineSimilarity(it, candidate) } ?: -1f
                }.sortedDescending()
                val score = sampleScores.take(minOf(2, sampleScores.size)).average().toFloat()
                profile to score
            }
            .sortedByDescending { it.second }
            .toList()

        val best = ranked.firstOrNull()
        val secondScore = ranked.getOrNull(1)?.second
        assignmentCount++
        val singleSampleRanked = if (usable.isEmpty()) emptyList() else profiles.map { profile ->
            profile to (usable.maxOfOrNull { candidate ->
                profile.prototypes.maxOfOrNull { cosineSimilarity(it, candidate) } ?: -1f
            } ?: -1f)
        }.sortedByDescending { it.second }
        val bestSingle = singleSampleRanked.firstOrNull()
        val secondSingleScore = singleSampleRanked.getOrNull(1)?.second
        val productionScore = best?.second ?: -1f
        val margin = if (best == null) -1f else best.second - (secondScore ?: -1f)
        val singleMargin = if (bestSingle == null) -1f
            else bestSingle.second - (secondSingleScore ?: -1f)
        listOf(0.48f, 0.54f, 0.58f, 0.64f, 0.70f).forEach { threshold ->
            val suffix = (threshold * 100).toInt().toString()
            if (best != null && productionScore >= threshold &&
                (secondScore == null || margin >= minimumMargin)
            ) {
                val key = "top2_t$suffix"
                experimentCounts[key] = (experimentCounts[key] ?: 0) + 1
            }
            if (bestSingle != null && bestSingle.second >= threshold &&
                (secondSingleScore == null || singleMargin >= minimumMargin)
            ) {
                val key = "best_t$suffix"
                experimentCounts[key] = (experimentCounts[key] ?: 0) + 1
            }
        }
        val matched = best?.first?.takeIf {
            best.second >= threshold &&
                (secondScore == null || best.second - secondScore >= minimumMargin)
        }

        val selected = if (matched != null) {
            val additions = usable.filter { candidate ->
                matched.prototypes.none { cosineSimilarity(it, candidate) >= PROTOTYPE_DUPLICATE_THRESHOLD }
            }
            val updated = (matched.prototypes + additions).takeLast(MAX_PROTOTYPES)
            profiles[profiles.indexOfFirst { it.id == matched.id }] =
                matched.copy(prototypes = updated, samples = matched.samples + usable.size)
            matched.id
        } else {
            "speaker-${nextSpeakerNumber++}".also { id ->
                if (usable.isNotEmpty()) profiles += SpeakerProfile(id, usable.take(MAX_PROTOTYPES), usable.size)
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
