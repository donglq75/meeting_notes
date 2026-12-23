package com.donglq.meetingnote

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Local deletion ledger. It stores opaque session IDs and URI hashes only;
 * human-readable meeting titles, audio names and transcript content are never written here.
 */
internal object DeletedSessionStore {
    data class Tombstone(
        val sessionId: String,
        val uriHash: String,
        val deletedAt: Long,
        val fingerprint: String = ""
    )

    private fun file(context: Context): File =
        File(File(context.applicationContext.filesDir, "deleted_sessions").apply { mkdirs() }, "tombstones.json")

    fun uriHash(audioUri: String): String = MessageDigest.getInstance("SHA-256")
        .digest(audioUri.toByteArray(Charsets.UTF_8))
        .take(16).joinToString("") { "%02x".format(it) }

    @Synchronized
    fun all(context: Context): List<Tombstone> = runCatching {
        val source = file(context)
        if (!source.isFile) return emptyList()
        val array = JSONObject(source.readText(Charsets.UTF_8)).optJSONArray("items") ?: JSONArray()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("sessionId")
                val hash = item.optString("uriHash")
                val at = item.optLong("deletedAt")
                val fingerprint = item.optString("fingerprint")
                if (id.isNotBlank() || hash.isNotBlank() || fingerprint.isNotBlank()) {
                    add(Tombstone(id, hash, at, fingerprint))
                }
            }
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun markDeleted(context: Context, audioUri: String) {
        val key = uriHash(audioUri)
        val syncKey = MessageDigest.getInstance("SHA-256")
            .digest(audioUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        val metadata = File(File(context.applicationContext.filesDir, "session_sync"), "sync_$syncKey.json")
        val metadataJson = runCatching {
            if (metadata.isFile) JSONObject(metadata.readText(Charsets.UTF_8)) else JSONObject()
        }.getOrDefault(JSONObject())
        val sessionId = metadataJson.optString("sessionId")
        val fingerprint = metadataJson.optString("fingerprint")

        // A previous sync bug could link two distinct local notes to the same Vault ID.
        // Deleting one must not leave its sibling linked to the ID being tombstoned:
        // detach every sibling first so it can be uploaded later as its own session.
        if (sessionId.isNotBlank()) {
            listSavedMeetingSessions(context)
                .asSequence()
                .filter { it.audioUri != audioUri }
                .forEach { sibling ->
                    val siblingKey = MessageDigest.getInstance("SHA-256")
                        .digest(sibling.audioUri.toByteArray(Charsets.UTF_8))
                        .take(12).joinToString("") { "%02x".format(it) }
                    val siblingMetadata = File(
                        File(context.applicationContext.filesDir, "session_sync"),
                        "sync_$siblingKey.json"
                    )
                    val sharesSessionId = runCatching {
                        siblingMetadata.isFile &&
                            JSONObject(siblingMetadata.readText(Charsets.UTF_8)).optString("sessionId") == sessionId
                    }.getOrDefault(false)
                    if (sharesSessionId) siblingMetadata.delete()
                }
        }
        add(context, Tombstone(sessionId, key, System.currentTimeMillis(), fingerprint))
    }

    @Synchronized
    fun add(context: Context, item: Tombstone) {
        val merged = (all(context).filterNot {
            (item.sessionId.isNotBlank() && it.sessionId == item.sessionId) ||
                (item.uriHash.isNotBlank() && it.uriHash == item.uriHash)
        } + item)
        file(context).writeText(JSONObject().put("items", JSONArray().apply {
            merged.forEach { tombstone ->
                put(JSONObject().put("sessionId", tombstone.sessionId)
                    .put("uriHash", tombstone.uriHash).put("deletedAt", tombstone.deletedAt)
                    .put("fingerprint", tombstone.fingerprint))
            }
        }).toString(), Charsets.UTF_8)
    }

    fun isDeletedUri(context: Context, audioUri: String): Boolean {
        val entries = all(context)
        val hash = uriHash(audioUri)
        // Local visibility is keyed only by this exact local URI. A shared Vault
        // sessionId must never hide a different local note; sibling links are detached
        // by markDeleted() before the deletion is recorded.
        return entries.any { it.uriHash == hash }
    }

    fun deletedSessionIds(context: Context): Set<String> =
        all(context).mapNotNull { it.sessionId.takeIf(String::isNotBlank) }.toSet()
}
