package com.donglq.meetingnote.sync

import com.donglq.meetingnote.MeetingWorkspace
import com.donglq.meetingnote.SegmentAnnotation

/**
 * Pure merge of two workspace snapshots.
 *
 * The primary snapshot wins scalar conflicts and same-ID item conflicts;
 * deletion IDs from either side suppress matching items on both sides.
 */
internal object WorkspaceMergeEngine {
    fun merge(primary: MeetingWorkspace, secondary: MeetingWorkspace): MeetingWorkspace {
        fun mergeText(a: String, b: String, separator: String = "\n"): String =
            listOf(a.trim(), b.trim()).filter { it.isNotEmpty() }.distinct().joinToString(separator)
        fun <T> union(a: List<T>, b: List<T>): List<T> = (a + b).distinct()
        val deletedIds = primary.deletedAnnotationIds + secondary.deletedAnnotationIds
        val annotations = linkedMapOf<String, SegmentAnnotation>()
        (secondary.segmentAnnotations.keys + primary.segmentAnnotations.keys).forEach { key ->
            val preferred = primary.segmentAnnotations[key]?.takeIf { it.id !in deletedIds }
            val extra = secondary.segmentAnnotations[key]?.takeIf { it.id !in deletedIds }
            if (preferred != null || extra != null) annotations[key] = when {
                preferred == null -> extra!!
                extra == null -> preferred
                else -> SegmentAnnotation(
                    note = mergeText(preferred.note, extra.note),
                    category = preferred.category.ifBlank { extra.category },
                    highlighted = preferred.highlighted || extra.highlighted,
                    hashtags = (preferred.hashtags.split(Regex("[,\\s]+")) + extra.hashtags.split(Regex("[,\\s]+")))
                        .filter { it.isNotBlank() }.distinct().joinToString(" "),
                    id = preferred.id
                )
            }
        }
        return MeetingWorkspace(
            title = primary.title.ifBlank { secondary.title },
            notes = mergeText(primary.notes, secondary.notes),
            keywords = (primary.keywords.split(Regex("[,\\s]+")) + secondary.keywords.split(Regex("[,\\s]+")))
                .filter { it.isNotBlank() }.distinct().joinToString(", "),
            timedNotes = union(primary.timedNotes, secondary.timedNotes).distinctBy { it.id }.filterNot { it.id in deletedIds },
            segmentAnnotations = annotations,
            personalReviewNotes = union(primary.personalReviewNotes, secondary.personalReviewNotes).distinctBy { it.id }.filterNot { it.id in deletedIds },
            transcriptHighlights = union(primary.transcriptHighlights, secondary.transcriptHighlights).distinctBy { it.id }.filterNot { it.id in deletedIds },
            deletedAnnotationIds = deletedIds
        )
    }
}
