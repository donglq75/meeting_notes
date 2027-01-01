package com.donglq.meetingnote.asr

import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reconciles the diarizer's window-local speaker IDs across a long recording.
 * Matching is based only on local 3D-Speaker embeddings; ambiguous matches create
 * a new identity instead of silently merging two people.
 */
internal class LongMeetingSpeakerReconciler(
    private val threshold: Float = 0.72f,
    private val minimumMargin: Float = 0.08f
) {
    private data class Centroid(
        val id: String,
        val vector: List<Float>,
        val samples: Int
    )

    private val centroids = mutableListOf<Centroid>()
    private companion object {
        const val MAX_CENTROID_WEIGHT = 4
    }
    private val claimedThisWindow = mutableMapOf<String, MutableList<Pair<Long, Long>>>()
    private val updatedThisWindow = mutableSetOf<String>()
    private var nextSpeakerNumber = 0

    fun exportState(): JSONObject {
        val savedCentroids = JSONArray()
        centroids.forEach { centroid ->
            val vector = JSONArray()
            centroid.vector.forEach(vector::put)
            savedCentroids.put(
                JSONObject()
                    .put("id", centroid.id)
                    .put("vector", vector)
                    .put("samples", centroid.samples)
            )
        }
        return JSONObject()
            .put("nextSpeakerNumber", nextSpeakerNumber)
            .put("centroids", savedCentroids)
    }

    fun restoreState(state: JSONObject) {
        centroids.clear()
        claimedThisWindow.clear()
        updatedThisWindow.clear()
        nextSpeakerNumber = state.optInt("nextSpeakerNumber", 0).coerceAtLeast(0)
        val savedCentroids = state.optJSONArray("centroids") ?: JSONArray()
        for (index in 0 until savedCentroids.length()) {
            val item = savedCentroids.optJSONObject(index) ?: continue
            val values = item.optJSONArray("vector") ?: continue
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
            val id = item.optString("id")
            if (valid && id.isNotBlank() && vector.size >= 64) {
                // Checkpoints normally contain normalized vectors; normalize on restore
                // too so matching can use a dot product without recomputing vector norms.
                val normalized = normalize(vector)
                if (normalized != null) {
                    centroids += Centroid(id, normalized, item.optInt("samples", 0).coerceAtLeast(0))
                }
            }
        }
        val highestNumber = centroids.mapNotNull { it.id.removePrefix("speaker-").toIntOrNull() }
            .maxOrNull()
        if (highestNumber != null) nextSpeakerNumber = maxOf(nextSpeakerNumber, highestNumber + 1)
    }

    fun beginWindow() {
        claimedThisWindow.clear()
        // Centroid adaptation is limited to one update per speaker per window,
        // not one update for the entire recording.
        updatedThisWindow.clear()
    }

    fun assign(
        localSpeakerId: Int,
        embeddings: List<List<Float>>,
        activeRanges: List<Pair<Long, Long>> = emptyList()
    ): String {
        require(localSpeakerId >= 0)
        val usable = embeddings.mapNotNull(::normalize).filter { it.size >= 64 }
        val mean = meanVector(usable)
        val ranked = if (mean == null) emptyList() else centroids
            .asSequence()
            .filter { candidate ->
                claimedThisWindow[candidate.id].orEmpty().none { claimedRange ->
                    activeRanges.any { range -> range.first < claimedRange.second && claimedRange.first < range.second }
                }
            }
            .map { it to cosineSimilarity(it.vector, mean) }
            .sortedByDescending { it.second }
            .toList()

        val best = ranked.firstOrNull()
        val secondScore = ranked.getOrNull(1)?.second
        val matched = best?.first?.takeIf {
            best.second >= threshold &&
                (secondScore == null || best.second - secondScore >= minimumMargin)
        }

        val selected = if (matched != null) {
            // Keep a short rolling history: equal-weight averaging lets one new
            // window move a long-established speaker centroid too abruptly.
            // Reuse an identity for non-overlapping fragments in this window, but
            // update its centroid only once so duplicate fragments cannot dominate it.
            if (matched.id !in updatedThisWindow) {
                val previousWeight = matched.samples.coerceIn(1, MAX_CENTROID_WEIGHT)
                val newWeight = usable.size.coerceAtLeast(1)
                val updated = weightedMeanVector(
                    matched.vector, previousWeight, mean!!, newWeight
                ) ?: matched.vector
                centroids[centroids.indexOfFirst { it.id == matched.id }] =
                    matched.copy(
                        vector = updated,
                        samples = (previousWeight + newWeight).coerceAtMost(MAX_CENTROID_WEIGHT)
                    )
                updatedThisWindow += matched.id
            }
            matched.id
        } else {
            "speaker-${nextSpeakerNumber++}".also { id ->
                if (mean != null) centroids += Centroid(id, mean, usable.size)
            }
        }
        claimedThisWindow.getOrPut(selected) { mutableListOf() }.addAll(activeRanges)
        return selected
    }

    private fun normalize(vector: List<Float>): List<Float>? {
        if (vector.isEmpty() || vector.any { !it.isFinite() }) return null
        val norm = sqrt(vector.sumOf { it.toDouble() * it.toDouble() })
        if (norm <= 1e-8) return null
        return vector.map { (it / norm).toFloat() }
    }

    private fun meanVector(vectors: List<List<Float>>): List<Float>? {
        if (vectors.isEmpty()) return null
        val dimension = vectors.first().size
        if (vectors.any { it.size != dimension }) return null
        val mean = List(dimension) { index -> vectors.sumOf { it[index].toDouble() }.toFloat() / vectors.size }
        return normalize(mean)
    }

    private fun weightedMeanVector(
        first: List<Float>,
        firstWeight: Int,
        second: List<Float>,
        secondWeight: Int
    ): List<Float>? {
        if (first.isEmpty() || first.size != second.size ||
            firstWeight <= 0 || secondWeight <= 0
        ) return null
        val totalWeight = firstWeight.toDouble() + secondWeight.toDouble()
        val combined = List(first.size) { index ->
            (((first[index].toDouble() * firstWeight) +
                (second[index].toDouble() * secondWeight)) / totalWeight).toFloat()
        }
        return normalize(combined)
    }

    private fun cosineSimilarity(first: List<Float>, second: List<Float>): Float {
        if (first.isEmpty() || first.size != second.size) return -1f
        // Both vectors are normalized when created and when restored from checkpoints.
        // Their cosine similarity is therefore just the dot product.
        var dot = 0.0
        first.indices.forEach { index ->
            dot += first[index].toDouble() * second[index].toDouble()
        }
        return dot.toFloat().coerceIn(-1f, 1f)
    }
}
