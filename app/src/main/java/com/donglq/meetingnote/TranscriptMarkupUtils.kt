package com.donglq.meetingnote

import com.donglq.meetingnote.TranscriptHighlight

/** Pure transcript selection and highlight-range operations. */
/** Expands a drag selection to complete Unicode words, including Vietnamese combining marks. */
internal fun snapTranscriptSelectionToWords(text: String, rawStart: Int, rawEnd: Int): IntRange? {
    if (text.isEmpty()) return null
    var start = rawStart.coerceIn(0, text.length)
    var end = rawEnd.coerceIn(0, text.length)
    if (end < start) { val swap = start; start = end; end = swap }
    if (end == start) return null
    if (start > 0 && start < text.length && Character.isLowSurrogate(text[start]) && Character.isHighSurrogate(text[start - 1])) start--
    if (end > 0 && end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end++
    fun isWordCodePoint(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return Character.isLetterOrDigit(codePoint) ||
            type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }
    while (start > 0) {
        val cp = text.codePointBefore(start)
        if (!isWordCodePoint(cp)) break
        start -= Character.charCount(cp)
    }
    while (end < text.length) {
        val cp = text.codePointAt(end)
        if (!isWordCodePoint(cp)) break
        end += Character.charCount(cp)
    }
    return if (end > start) start until end else null
}

/** Merges overlapping or directly adjacent ranges of the same markup kind/color only. */
internal fun rangesTouchAcrossWhitespace(
    firstStart: Int, firstEnd: Int, secondStart: Int, secondEnd: Int, text: String
): Boolean {
    if (firstStart <= secondEnd && firstEnd >= secondStart) return true
    val leftEnd = minOf(firstEnd, secondEnd)
    val rightStart = maxOf(firstStart, secondStart)
    if (leftEnd > rightStart || leftEnd < 0 || rightStart > text.length) return false
    return text.substring(leftEnd, rightStart).all { it.isWhitespace() }
}

/** Merges same-color ranges even when separated only by transcript whitespace/newlines. */
internal fun mergeAdjacentMarkupRanges(
    existing: List<TranscriptHighlight>,
    incoming: TranscriptHighlight,
    transcriptText: String = ""
): List<TranscriptHighlight> {
    var start = incoming.start
    var end = incoming.end
    val mergeable = existing.filter { it.colorHex == incoming.colorHex }
    var changed: Boolean
    do {
        changed = false
        mergeable.forEach { item ->
            if (rangesTouchAcrossWhitespace(item.start, item.end, start, end, transcriptText) &&
                (item.start < start || item.end > end)) {
                start = minOf(start, item.start)
                end = maxOf(end, item.end)
                changed = true
            }
        }
    } while (changed)
    val retained = existing.filterNot {
        it.colorHex == incoming.colorHex && rangesTouchAcrossWhitespace(it.start, it.end, start, end, transcriptText)
    }
    // A merged range is a new logical object. The caller records every consumed
    // range ID in the deletion ledger so a stale remote copy cannot win by ID.
    return (retained + TranscriptHighlight(start, end, incoming.colorHex, incoming.id))
        .sortedWith(compareBy<TranscriptHighlight> { it.start }.thenBy { it.end })
}

/** Removes markup beneath a new stroke, preserving any non-covered left/right fragments. */
internal fun eraseMarkupRange(
    existing: List<TranscriptHighlight>,
    eraseStart: Int,
    eraseEnd: Int,
    newId: () -> String = ::newNoteItemId
): List<TranscriptHighlight> {
    if (eraseEnd <= eraseStart) return existing
    return existing.flatMap { item ->
    if (item.end <= eraseStart || item.start >= eraseEnd) listOf(item)
    else buildList {
        val keepLeft = item.start < eraseStart
        val keepRight = item.end > eraseEnd
        // Any changed range gets a fresh identity. The caller tombstones the old ID.
        if (keepLeft) add(item.copy(end = eraseStart, id = newId()))
        if (keepRight) add(item.copy(start = eraseEnd, id = newId()))
    }
    }.filter { it.end > it.start }.sortedBy { it.start }
}
