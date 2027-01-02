package com.donglq.meetingnote

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.runtime.saveable.Saver
import android.provider.OpenableColumns

/** Audio document metadata selected through Android's Storage Access Framework. */
internal data class AudioSelection(val uri: Uri, val name: String, val sizeBytes: Long?)

/**
 * Resolves optional display metadata without allowing an unreliable document provider
 * to prevent audio import. A URI-derived fallback is always returned.
 */
internal fun describeAudio(contentResolver: ContentResolver, uri: Uri): AudioSelection {
    // SAF/document providers are external boundaries: query(), cursor access,
    // and even DISPLAY_NAME/SIZE may throw for stale or unusual document URIs.
    // Metadata is optional; a provider failure must never crash the Activity.
    val selection = runCatching {
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameIndex >= 0) runCatching { cursor.getString(nameIndex) }.getOrNull() else null
            val size = if (sizeIndex >= 0) runCatching {
                if (cursor.isNull(sizeIndex)) null else cursor.getLong(sizeIndex)
            }.getOrNull() else null
            AudioSelection(uri, name?.takeIf { it.isNotBlank() } ?: "Tệp âm thanh", size)
        }
    }.getOrNull()
    return selection ?: AudioSelection(uri, uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "Tệp âm thanh", null)
}

/** Persists the selected audio URI across Activity/process recreation. */
internal val audioSelectionSaver = Saver<AudioSelection?, String>(
    save = { audio -> audio?.uri?.toString().orEmpty() },
    restore = { savedUri ->
        savedUri.takeIf { it.isNotBlank() }?.let { value ->
            val uri = Uri.parse(value)
            AudioSelection(uri, uri.lastPathSegment ?: "Tệp âm thanh", null)
        }
    }
)
