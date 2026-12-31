package com.donglq.meetingnote

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.withStyle

/**
 * Adds note markers only to the rendered transcript. The underlying TextFieldValue,
 * saved ASR segments, search text and exports remain free of marker glyphs.
 */
internal class TranscriptNoteMarkerTransformation(
    private val notes: List<PersonalReviewNote>,
    private val markerTransparent: Boolean = false
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {        val positions = resolvePersonalNoteAnchors(text.text, notes).map { it.second }.distinct().sorted()
        if (positions.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val marker = " ▲"
        val transformed = buildAnnotatedString {
            var cursor = 0
            positions.forEach { position ->
                val safe = position.coerceIn(cursor, text.length)
                append(text.subSequence(cursor, safe))
                withStyle(SpanStyle(color = if (markerTransparent) Color.Transparent else Color(0xFFE0A52B), fontWeight = FontWeight.Bold)) { append(marker) }
                cursor = safe
            }
            append(text.subSequence(cursor, text.length))
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                val safe = offset.coerceIn(0, text.length)
                return safe + positions.count { it <= safe } * marker.length
            }
            override fun transformedToOriginal(offset: Int): Int {
                val safe = offset.coerceIn(0, transformed.length)
                var removed = 0
                for (position in positions) {
                    val markerStart = position + removed
                    if (safe < markerStart) break
                    if (safe <= markerStart + marker.length) return position
                    removed += marker.length
                }
                return (safe - removed).coerceIn(0, text.length)
            }
        }
        return TransformedText(transformed, mapping)
    }
}

internal fun resolvePersonalNoteAnchors(
    transcript: String,
    notes: List<PersonalReviewNote>
): List<Pair<PersonalReviewNote, Int>> = notes.mapNotNull { note ->
    val start = if (note.anchorStart >= 0 && note.anchorEnd > note.anchorStart &&
        note.anchorEnd <= transcript.length &&
        transcript.substring(note.anchorStart, note.anchorEnd).trim() == note.quote.trim()
    ) note.anchorStart else {
        val contextAt = note.anchorContext.takeIf { it.isNotBlank() }?.let { transcript.indexOf(it) } ?: -1
        val quoteInContext = note.anchorContext.indexOf(note.quote)
        if (contextAt >= 0 && quoteInContext >= 0) contextAt + quoteInContext
        else transcript.indexOf(note.quote).takeIf { it >= 0 }
    }
    val end = if (start == note.anchorStart && note.anchorEnd > start) note.anchorEnd
        else start?.plus(note.quote.length)
    end?.takeIf { it in 1..transcript.length }?.let { note to it }
}

internal fun findPersonalNoteAtPosition(
    transcript: String,
    notes: List<PersonalReviewNote>,
    layout: TextLayoutResult,
    touchX: Float,
    touchY: Float,
    touchRadiusPx: Float
): PersonalReviewNote? {
    val anchors = resolvePersonalNoteAnchors(transcript, notes).sortedBy { it.second }
    var insertedCharacters = 0
    for ((note, anchorEnd) in anchors) {
        // The transformation inserts " ▲" after each anchor. Hit-test the
        // actual triangle glyph's layout box, not the caret offset returned
        // by getOffsetForPosition (which is ambiguous at line and viewport edges).
        val triangleOffset = anchorEnd + insertedCharacters + 1
        if (triangleOffset in 0 until layout.layoutInput.text.length) {
            val glyph = layout.getBoundingBox(triangleOffset)
            if (touchX >= glyph.left - touchRadiusPx &&
                touchX <= glyph.right + touchRadiusPx &&
                touchY >= glyph.top - touchRadiusPx &&
                touchY <= glyph.bottom + touchRadiusPx
            ) return note
        }
        insertedCharacters += 2
    }
    return null
}

