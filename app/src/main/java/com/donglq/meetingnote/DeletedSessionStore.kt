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
        val merged = mergeDeletionTombstones(all(context), item)
        file(context).writeText(JSONObject().put("items", JSONArray().apply {
            merged.forEach { tombstone ->
                put(JSONObject().put("sessionId", tombstone.sessionId)
                    .put("uriHash", tombstone.uriHash).put("deletedAt", tombstone.deletedAt)
                    .put("fingerprint", tombstone.fingerprint))
            }
        }).toString(), Charsets.UTF_8)
    }

    /**
     * A deliberate fresh ASR run on an audio URI starts a new local note lifecycle.
     * Remove only the URI-based local visibility marker; retain the old Vault ID and
     * fingerprint so its remote deletion remains authoritative and the new local
     * note can be uploaded as a separate session.
     */
    @Synchronized
    fun reviveForFreshAsr(context: Context, audioUri: String) {
        val hash = uriHash(audioUri)
        val remaining = all(context).mapNotNull { item ->
            if (item.uriHash != hash) item
            else item.copy(uriHash = "").takeIf {
                it.sessionId.isNotBlank() || it.fingerprint.isNotBlank()
            }
        }
        file(context).writeText(JSONObject().put("items", JSONArray().apply {
            remaining.forEach { item ->
                put(JSONObject().put("sessionId", item.sessionId)
                    .put("uriHash", item.uriHash).put("deletedAt", item.deletedAt)
                    .put("fingerprint", item.fingerprint))
            }
        }).toString(), Charsets.UTF_8)
    }

    /**
     * Reconcile a locally generated transcript that was saved after the note was
     * deleted. Deletion removes the old draft, so a non-empty draft newer than the
     * URI tombstone is evidence of an explicit re-ASR, even across app upgrades.
     * Older drafts remain hidden; Vault identity tombstones are always retained.
     */
    @Synchronized
    fun reviveForFreshLocalDraft(context: Context, audioUri: String, draftModifiedAt: Long): Boolean {
        val hash = uriHash(audioUri)
        val entries = all(context)
        val hasNewerDraft = entries.any {
            it.uriHash == hash && isFreshLocalDraftAfterDeletion(it.deletedAt, draftModifiedAt)
        }
        if (!hasNewerDraft) return false
        val remaining = entries.mapNotNull { item ->
            if (item.uriHash != hash) item
            else item.copy(uriHash = "").takeIf {
                it.sessionId.isNotBlank() || it.fingerprint.isNotBlank()
            }
        }
        file(context).writeText(JSONObject().put("items", JSONArray().apply {
            remaining.forEach { item ->
                put(JSONObject().put("sessionId", item.sessionId)
                    .put("uriHash", item.uriHash).put("deletedAt", item.deletedAt)
                    .put("fingerprint", item.fingerprint))
            }
        }).toString(), Charsets.UTF_8)
        return true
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


internal enum class LocalTombstoneAction {
    NONE,
    DELETE
}

/**
 * Decide whether a local payload is covered by a tombstone.
 * A matching Vault session ID is authoritative: offline edits do not cancel a
 * deletion. Fingerprints are only a fallback for legacy records without that ID.
 */
internal fun classifyLocalTombstoneMatch(
    localSessionId: String,
    localFingerprint: String,
    tombstoneSessionId: String,
    tombstoneFingerprint: String
): LocalTombstoneAction {
    val localHasSessionId = localSessionId.isNotBlank()
    val tombstoneHasSessionId = tombstoneSessionId.isNotBlank()
    // When both sides have a durable identity, it is authoritative in both
    // directions: a mismatch must preserve the local session even if its content
    // happens to have the same fingerprint as another (independent) session.
    if (localHasSessionId && tombstoneHasSessionId) {
        return if (localSessionId == tombstoneSessionId) {
            LocalTombstoneAction.DELETE
        } else {
            LocalTombstoneAction.NONE
        }
    }
    // Fingerprints are a compatibility fallback only when at least one side
    // lacks a session ID (legacy/unlinked records).
    if (tombstoneFingerprint.isNotBlank() && localFingerprint.isNotBlank() &&
        localFingerprint.equals(tombstoneFingerprint, ignoreCase = true)
    ) return LocalTombstoneAction.DELETE
    return LocalTombstoneAction.NONE
}


/** Apply the same identity rule to remote manifests as to local records. */
internal fun isSessionCoveredByDeletionTombstone(
    sessionId: String,
    fingerprint: String,
    tombstone: DeletedSessionStore.Tombstone
): Boolean = classifyLocalTombstoneMatch(
    localSessionId = sessionId,
    localFingerprint = fingerprint,
    tombstoneSessionId = tombstone.sessionId,
    tombstoneFingerprint = tombstone.fingerprint
) == LocalTombstoneAction.DELETE

/**
 * Merge a weaker copy of a deletion marker without discarding identity fields
 * already learned locally. In particular, an old cloud marker with the same
 * sessionId but an empty fingerprint must never erase a locally-known fingerprint.
 */
internal fun mergeDeletionTombstones(
    existing: List<DeletedSessionStore.Tombstone>,
    item: DeletedSessionStore.Tombstone
): List<DeletedSessionStore.Tombstone> {
    val sessionIndex = item.sessionId.takeIf { it.isNotBlank() }
        ?.let { id -> existing.indexOfFirst { it.sessionId == id } }
        ?: -1
    val uriIndex = if (sessionIndex >= 0 || item.uriHash.isBlank()) -1 else {
        existing.indexOfFirst {
            it.uriHash == item.uriHash &&
                (it.sessionId.isBlank() || item.sessionId.isBlank())
        }
    }
    val index = if (sessionIndex >= 0) sessionIndex else uriIndex
    if (index < 0) return existing + item

    val old = existing[index]
    val merged = old.copy(
        sessionId = item.sessionId.ifBlank { old.sessionId },
        uriHash = item.uriHash.ifBlank { old.uriHash },
        deletedAt = maxOf(old.deletedAt, item.deletedAt),
        fingerprint = item.fingerprint.ifBlank { old.fingerprint }
    )
    return existing.toMutableList().also { it[index] = merged }
}


internal fun isFreshLocalDraftAfterDeletion(deletedAt: Long, draftModifiedAt: Long): Boolean =
    draftModifiedAt > deletedAt
