package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure plaintext codec for encrypted Vault session manifests.
 *
 * Field names, insertion order, optional-field behavior and the MNMANIFEST1
 * envelope are intentionally kept compatible with existing Vault objects.
 */
internal object VaultSessionManifestCodec {
    private val magic = "MNMANIFEST1".toByteArray(Charsets.US_ASCII)

    fun magicBytes(): ByteArray = magic.copyOf()

    fun createSessionManifest(
        sessionId: String,
        revision: Long,
        createdAt: Long,
        updatedAt: Long,
        audioName: String,
        audioLength: Long,
        contentFingerprint: String,
        audioFingerprint: String,
        chunkIds: List<String>,
        workspace: JSONObject,
        workspaceEvents: JSONArray,
        transcript: List<TranscriptSegment>
    ): JSONObject = JSONObject()
        .put("format", "MN-SESSION-2")
        .put("sessionId", sessionId)
        .put("revision", revision)
        .put("createdAt", createdAt)
        .put("updatedAt", updatedAt)
        .put("audioName", audioName)
        .put("audioLength", audioLength)
        // Stable content identity lets deletion markers cover legacy duplicate
        // Vault session IDs created for the same local meeting on older builds.
        .put("contentFingerprint", contentFingerprint)
        .put("audioFingerprint", audioFingerprint)
        .put("chunkIds", JSONArray(chunkIds))
        .put("workspace", workspace)
        // Immutable per-item operations travel with every new revision. Older
        // manifests remain readable because this field is optional.
        .put("workspaceEvents", workspaceEvents)
        .put("transcript", JSONArray().apply {
            transcript.forEach { segment ->
                put(JSONObject()
                    .put("startMs", segment.startMs)
                    .put("endMs", segment.endMs)
                    .put("text", segment.text)
                    .put("speakerId", segment.speakerId ?: JSONObject.NULL))
            }
        })

    fun encode(manifest: JSONObject): ByteArray =
        magic + manifest.toString().toByteArray(Charsets.UTF_8)

    /** Decodes only the envelope and JSON; callers retain their existing format/identity validation. */
    fun decode(plain: ByteArray): JSONObject {
        require(plain.size > magic.size && plain.hasMagic()) { "Invalid Vault manifest envelope." }
        return JSONObject(
            String(plain, magic.size, plain.size - magic.size, Charsets.UTF_8)
        )
    }

    private fun ByteArray.hasMagic(): Boolean =
        size >= magic.size && magic.indices.all { this[it] == magic[it] }
}
