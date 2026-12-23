package com.donglq.meetingnote.sync

import java.security.MessageDigest

/**
 * Duplicate identity follows the user's note-level rule: exact same title,
 * important-content text and hashtags. Audio bytes and ASR transcript are
 * deliberately excluded because two recordings can differ while the note is
 * still an accidental duplicate.
 */
internal fun exactMeetingDuplicateKey(title: String, notes: String, keywords: String = ""): String? {
    if (notes.isBlank()) return null
    val digest = MessageDigest.getInstance("SHA-256")
    listOf(title, notes, keywords).forEach { value ->
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
        digest.update(0.toByte())
        digest.update(bytes)
        digest.update(0.toByte())
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Removes the generated restore prefix from a filename fallback, not from a user title. */
internal fun stableMeetingNoteTitle(title: String, audioName: String): String =
    title.ifBlank { audioName.replace(Regex("^Restored_[0-9a-fA-F]{8}_"), "") }
