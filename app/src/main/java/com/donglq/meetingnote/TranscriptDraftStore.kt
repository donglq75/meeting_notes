package com.donglq.meetingnote

import android.content.Context
import com.donglq.meetingnote.core.asr.TranscriptSegment
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Owns the local JSON draft lifecycle for imported and recorded transcripts.
 * Persistence format and validation are intentionally kept compatible.
 */
internal object TranscriptDraftStore {
    private fun transcriptDraftFile(context: android.content.Context, audio: AudioSelection): File {
        val key = MessageDigest.getInstance("SHA-256")
            .digest(audio.uri.toString().toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, "transcripts").apply { mkdirs() }, "draft_" + key + ".json")
    }
    
    fun save(context: android.content.Context, audio: AudioSelection, segments: List<TranscriptSegment>) {
        val file = transcriptDraftFile(context, audio)
        val existingCreatedAt = runCatching {
            if (file.isFile) JSONObject(readAtomicText(file)).optLong("createdAt", 0L) else 0L
        }.getOrDefault(0L)
        val createdAt = existingCreatedAt.takeIf { it > 0L }
            ?: meetingCreatedAt(audio.name, audio.uri.toString()).takeIf { it > 0L }
            ?: System.currentTimeMillis()
        val root = JSONObject()
            .put("audioUri", audio.uri.toString())
            .put("audioName", audio.name)
            .put("createdAt", createdAt)
            .put("originalText", formatTranscriptSegments(segments))
            .put("segments", JSONArray().apply {
                segments.forEach { segment ->
                    put(JSONObject()
                        .put("startMs", segment.startMs)
                        .put("endMs", segment.endMs)
                        .put("text", segment.text)
                        .put("speakerId", segment.speakerId)
                        .put("rawText", segment.rawText)
                        .put("speakerEmbedding", segment.speakerEmbedding?.let { vector -> JSONArray().apply { vector.forEach { put(it.toDouble()) } } }))
                }
            })
        val serialized = root.toString()
        if (!file.isFile || runCatching { readAtomicText(file) }.getOrNull() != serialized) {
            writeAtomicText(file, serialized)
            ActivityLog.record(
                context, "TRANSCRIPT", "draft_saved",
                details = mapOf(
                    "segmentCount" to segments.size,
                    "textChars" to formatTranscriptSegments(segments).length,
                    "bytes" to file.length()
                )
            )
        }
    }
    
    fun load(context: android.content.Context, audio: AudioSelection): List<TranscriptSegment>? {
        val file = transcriptDraftFile(context, audio)
        if (!file.isFile) {
            ActivityLog.record(
                context, "TRANSCRIPT", "draft_missing", "WARN",
                details = mapOf("uriScheme" to audio.uri.scheme)
            )
            return null
        }
        return try {
            val root = JSONObject(readAtomicText(file))
            if (root.optString("audioUri") != audio.uri.toString()) {
                ActivityLog.record(context, "TRANSCRIPT", "draft_uri_mismatch", "WARN")
                return null
            }
            val items = root.optJSONArray("segments")
            if (items == null) {
                ActivityLog.record(context, "TRANSCRIPT", "draft_segments_missing", "WARN")
                return null
            }
            val segments = buildList {
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    add(TranscriptSegment(
                        startMs = item.optLong("startMs"),
                        endMs = item.optLong("endMs"),
                        text = item.optString("text"),
                        speakerId = item.optString("speakerId").takeIf { it.isNotBlank() },
                        rawText = item.optString("rawText").takeIf { it.isNotBlank() },
                        speakerEmbedding = item.optJSONArray("speakerEmbedding")?.let { vector ->
                            buildList { for (vectorIndex in 0 until vector.length()) add(vector.optDouble(vectorIndex).toFloat()) }
                        }
                    ))
                }
            }
            ActivityLog.record(
                context, "TRANSCRIPT", "draft_loaded",
                if (segments.isEmpty()) "WARN" else "OK",
                details = mapOf(
                    "segmentCount" to segments.size,
                    "textChars" to formatTranscriptSegments(segments).length,
                    "bytes" to file.length()
                )
            )
            segments
        } catch (error: Exception) {
            ActivityLog.record(context, "TRANSCRIPT", "draft_load_failed", "ERROR", error = error)
            null
        }
    }
}
