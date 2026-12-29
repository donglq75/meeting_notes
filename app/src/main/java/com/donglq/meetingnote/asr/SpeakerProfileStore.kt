package com.donglq.meetingnote.asr

import android.content.Context
import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.sqrt

/**
 * Explicitly confirmed, device-local speaker learning.
 *
 * Only embeddings attached to segments that a user assigns to a speaker are
 * enrolled. Raw audio is never retained here, and this store is outside Vault
 * sync/backup. Matching requires multiple confirmed samples and a conservative
 * cosine threshold; otherwise the diarizer's original label is preserved.
 */
internal object SpeakerProfileStore {
    private const val FILE_NAME = "speaker_profiles.json"
    private const val MAX_SAMPLES_PER_PROFILE = 12
    private const val MIN_SAMPLES_FOR_MATCH = 2
    private const val MIN_SEGMENT_MS = 2_500L
    private const val MAX_SEGMENT_MS = 14_000L
    private const val MATCH_THRESHOLD = 0.78f
    private val lock = Any()

    data class Profile(
        val id: String,
        val samples: List<List<Float>>
    )

    fun recordConfirmedAssignments(
        context: Context,
        segments: List<TranscriptSegment>
    ): Int = synchronized(lock) {
        val profiles = readProfiles(fileFor(context)).associateBy { it.id }.toMutableMap()
        var added = 0
        segments.forEach { segment ->
            val id = segment.speakerId
                ?.removePrefix("profile:")
                ?.takeIf { it.isNotBlank() }
                ?: return@forEach
            val duration = segment.endMs - segment.startMs
            if (duration !in MIN_SEGMENT_MS..MAX_SEGMENT_MS) return@forEach
            val embedding = normalizeEmbedding(segment.speakerEmbedding) ?: return@forEach
            val current = profiles[id] ?: Profile(id, emptyList())
            if (current.samples.any { cosineSimilarity(it, embedding) >= 0.995f }) return@forEach
            profiles[id] = current.copy(samples = (current.samples + listOf(embedding)).takeLast(MAX_SAMPLES_PER_PROFILE))
            added++
        }
        if (added > 0) writeProfiles(fileFor(context), profiles.values.toList())
        added
    }

    fun hasMatchableProfiles(context: Context): Boolean = synchronized(lock) {
        readProfiles(fileFor(context)).any { it.samples.size >= MIN_SAMPLES_FOR_MATCH }
    }

    fun applyMatches(
        context: Context,
        segments: List<TranscriptSegment>
    ): List<TranscriptSegment> {
        val profiles = synchronized(lock) {
            readProfiles(fileFor(context)).filter { it.samples.size >= MIN_SAMPLES_FOR_MATCH }
        }
        if (profiles.isEmpty()) return segments

        // Decide at speaker-cluster level, not independently for every sentence.
        // Two representative utterances must agree before relabelling the whole
        // diarizer cluster; this avoids flickering profile IDs between turns.
        val matchedBySpeaker = segments
            .filter { it.speakerId != null }
            .groupBy { it.speakerId!! }
            .mapNotNull { (speakerId, turns) ->
                val votes = turns.mapNotNull { segment ->
                    val duration = segment.endMs - segment.startMs
                    if (duration !in MIN_SEGMENT_MS..MAX_SEGMENT_MS) return@mapNotNull null
                    val embedding = normalizeEmbedding(segment.speakerEmbedding) ?: return@mapNotNull null
                    bestMatch(embedding, profiles, MATCH_THRESHOLD)
                }
                if (votes.isEmpty()) null
                else {
                    val winner = votes.groupingBy { it.id }.eachCount().entries
                        .sortedByDescending { it.value }.first()
                    val agrees = votes.count { it.id == winner.key }
                    if (votes.size >= 2 && agrees < 2) null
                    else speakerId to winner.key
                }
            }.toMap()

        return segments.map { segment ->
            val original = segment.speakerId ?: return@map segment
            val profileId = matchedBySpeaker[original] ?: return@map segment
            segment.copy(speakerId = "profile:$profileId")
        }
    }

    fun profiles(context: Context): List<Profile> = synchronized(lock) {
        readProfiles(fileFor(context))
    }

    fun deleteProfile(context: Context, id: String) = synchronized(lock) {
        val file = fileFor(context)
        writeProfiles(file, readProfiles(file).filterNot { it.id == id })
    }

    fun clear(context: Context) = synchronized(lock) {
        fileFor(context).delete()
    }

    internal fun bestMatch(
        embedding: List<Float>,
        profiles: List<Profile>,
        threshold: Float = MATCH_THRESHOLD
    ): Profile? {
        val ranked = profiles
            .filter { it.samples.size >= MIN_SAMPLES_FOR_MATCH }
            .map { profile -> profile to profile.samples.maxOf { cosineSimilarity(it, embedding) } }
            .sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return null
        val secondScore = ranked.getOrNull(1)?.second
        return best.first.takeIf {
            best.second >= threshold && (secondScore == null || best.second - secondScore >= 0.08f)
        }
    }

    internal fun cosineSimilarity(first: List<Float>, second: List<Float>): Float {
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

    private fun normalizeEmbedding(value: List<Float>?): List<Float>? {
        if (value == null || value.size !in 64..1_024 || value.any { !it.isFinite() }) return null
        val norm = sqrt(value.sumOf { it.toDouble() * it.toDouble() })
        if (norm <= 1e-8) return null
        return value.map { (it / norm).toFloat() }
    }

    private fun fileFor(context: Context): File =
        File(File(context.applicationContext.noBackupFilesDir, "speaker_learning"), FILE_NAME)

    private fun readProfiles(file: File): List<Profile> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val items = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val id = item.optString("id").trim()
                    val samplesJson = item.optJSONArray("samples") ?: continue
                    if (id.isBlank()) continue
                    val samples = buildList {
                        for (sampleIndex in 0 until samplesJson.length()) {
                            val vectorJson = samplesJson.optJSONArray(sampleIndex) ?: continue
                            val vector = buildList {
                                for (valueIndex in 0 until vectorJson.length()) {
                                    add(vectorJson.optDouble(valueIndex, Double.NaN).toFloat())
                                }
                            }
                            normalizeEmbedding(vector)?.let(::add)
                        }
                    }
                    if (samples.isNotEmpty()) add(Profile(id, samples.takeLast(MAX_SAMPLES_PER_PROFILE)))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeProfiles(file: File, profiles: List<Profile>) {
        file.parentFile?.mkdirs()
        val json = JSONArray()
        profiles.sortedBy { it.id }.forEach { profile ->
            json.put(JSONObject()
                .put("id", profile.id)
                .put("samples", JSONArray().apply {
                    profile.samples.forEach { vector -> put(JSONArray().apply { vector.forEach { put(it.toDouble()) } }) }
                }))
        }
        val temporary = File(file.parentFile, file.name + ".tmp")
        temporary.writeText(json.toString(), Charsets.UTF_8)
        if (file.exists()) file.delete()
        check(temporary.renameTo(file)) { "Could not atomically save local speaker profiles." }
    }
}
