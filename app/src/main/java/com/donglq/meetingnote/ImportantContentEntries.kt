package com.donglq.meetingnote

/** A non-blank NDQT line and its zero-based occurrence among identical lines. */
internal data class ImportantContentEntry(
    val text: String,
    val occurrence: Int
)

/**
 * Splits NDQT once and counts duplicate lines in a single pass.
 *
 * This preserves the previous split/filter semantics while avoiding repeated
 * full-list scans for every row rendered in the workspace.
 */
internal fun buildImportantContentEntries(text: String): List<ImportantContentEntry> {
    val occurrences = HashMap<String, Int>()
    return text.split("\n")
        .asSequence()
        .filter { it.isNotBlank() }
        .map { line ->
            val occurrence = occurrences[line] ?: 0
            occurrences[line] = occurrence + 1
            ImportantContentEntry(line, occurrence)
        }
        .toList()
}
