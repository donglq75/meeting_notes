package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import com.donglq.meetingnote.readAtomicText
import com.donglq.meetingnote.writeAtomicText
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Persists local transcript drafts using the existing URI-keyed file and JSON schema.
 * Legacy rawText and speakerEmbedding values remain readable, but writes retain the
 * historical compact schema and never serialize local-only speaker embeddings.
 *
 * Uses the same atomic file helpers as the original VaultSessionSync implementation
 * so a process interruption cannot leave a partially-written transcript draft.
 */
internal class VaultTranscriptDraftStore(
    private val filesDir: File,
    private val readText: (File) -> String = ::readAtomicText,
    private val writeText: (File, String) -> Unit = ::writeAtomicText
) {
    private fun draftFile(audioUri: String): File {
        val key = MessageDigest.getInstance("SHA-256")
            .digest(audioUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return File(File(filesDir, "transcripts"), "draft_$key.json")
    }

    fun read(audioUri: String): List<TranscriptSegment> = runCatching {
        val file = draftFile(audioUri)
        if (!file.isFile) return@runCatching emptyList()
        val root = JSONObject(readText(file))
        if (root.optString("audioUri") != audioUri) return@runCatching emptyList()
        val array = root.optJSONArray("segments") ?: JSONArray()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(TranscriptSegment(
                    startMs = item.optLong("startMs"),
                    endMs = item.optLong("endMs"),
                    text = item.optString("text"),
                    speakerId = item.optString("speakerId").takeIf { it.isNotBlank() && it != "null" },
                    rawText = item.optString("rawText").takeIf { it.isNotBlank() && it != "null" },
                    speakerEmbedding = item.optJSONArray("speakerEmbedding")?.let { vector ->
                        buildList {
                            for (vectorIndex in 0 until vector.length()) {
                                add(vector.optDouble(vectorIndex).toFloat())
                            }
                        }
                    }
                ))
            }
        }
    }.getOrDefault(emptyList())

    fun save(audioUri: String, audioName: String, segments: List<TranscriptSegment>, createdAt: Long) {
        val file = draftFile(audioUri)
        file.parentFile?.mkdirs()
        val json = JSONObject().put("audioUri", audioUri).put("audioName", audioName)
            .put("createdAt", createdAt)
            .put("originalText", segments.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(" "))
            .put("segments", JSONArray().apply {
                segments.forEach { put(JSONObject().put("startMs", it.startMs).put("endMs", it.endMs)
                    .put("text", it.text).put("speakerId", it.speakerId ?: JSONObject.NULL)) }
            })
        writeText(file, json.toString())
    }
}
