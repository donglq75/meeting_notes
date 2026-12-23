package com.donglq.meetingnote.sync

import java.security.MessageDigest

/**
 * Exact duplicate identity for a meeting note.
 *
 * The content fingerprint is generated from the complete audio payload, workspace
 * JSON (including its title) and transcript. Keeping title as a separate component
 * makes the product rule explicit: both title and complete content must match.
 */
internal fun exactMeetingDuplicateKey(title: String, contentFingerprint: String): String? {
    if (contentFingerprint.isBlank()) return null
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(title.toByteArray(Charsets.UTF_8))
    digest.update(0.toByte())
    digest.update(contentFingerprint.lowercase().toByteArray(Charsets.US_ASCII))
    return digest.digest().joinToString("") { "%02x".format(it) }
}
