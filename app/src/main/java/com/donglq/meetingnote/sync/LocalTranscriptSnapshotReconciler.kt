package com.donglq.meetingnote.sync

import com.donglq.meetingnote.core.asr.TranscriptSegment

/**
 * Reconciles caller and durable transcript snapshots without guessing between edits.
 *
 * Synced identity is timing, text and speaker assignment. Local-only ASR metadata
 * is carried forward from either compatible snapshot and is never part of identity.
 */
internal object LocalTranscriptSnapshotReconciler {
    fun merge(
        caller: List<TranscriptSegment>,
        persisted: List<TranscriptSegment>
    ): List<TranscriptSegment>? {
        if (caller.isEmpty()) return persisted
        if (persisted.isEmpty()) return caller

        fun sameSyncedSegment(a: TranscriptSegment, b: TranscriptSegment): Boolean =
            a.startMs == b.startMs && a.endMs == b.endMs &&
                a.text == b.text && a.speakerId == b.speakerId

        fun isOrderedSubset(shorter: List<TranscriptSegment>, longer: List<TranscriptSegment>): Boolean {
            var cursor = 0
            for (candidate in longer) {
                if (cursor < shorter.size && sameSyncedSegment(shorter[cursor], candidate)) cursor++
            }
            return cursor == shorter.size
        }

        val selected = when {
            isOrderedSubset(caller, persisted) -> persisted
            isOrderedSubset(persisted, caller) -> caller
            else -> return null
        }

        return selected.map { segment ->
            val richer = (listOf(caller, persisted).asSequence().flatten())
                .firstOrNull { sameSyncedSegment(it, segment) }
            segment.copy(
                rawText = segment.rawText?.takeIf { it.isNotBlank() }
                    ?: richer?.rawText?.takeIf { it.isNotBlank() },
                speakerEmbedding = segment.speakerEmbedding ?: richer?.speakerEmbedding
            )
        }
    }
}
