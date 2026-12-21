package com.donglq.meetingnote.asr

import java.util.Locale

/**
 * Makes all-uppercase ASR output readable without rewriting mixed-case text
 * that may already have been edited by the user.
 */
object TranscriptTextFormatter {
    private val vietnameseLocale = Locale("vi", "VN")
    private val acronyms = listOf(
        "AI", "ASR", "BIM", "MEP", "QLDA", "HĐKT", "TVTK", "CĐT",
        "BVTC", "TKCS", "TKKT", "ARCH", "STR", "INT", "ELV", "IT",
        "VIN", "VINT", "PĐ"
    )

    fun format(text: String): String {
        if (text.isBlank()) return text
        val letters = text.filter { it.isLetter() }
        var result = text
        if (letters.isNotEmpty() && letters.all { it.isUpperCase() }) {
            result = text.lowercase(vietnameseLocale)
            result = Regex("(^|[.!?]\\s+)([\\p{L}])").replace(result) { match ->
                match.groupValues[1] + match.groupValues[2].uppercase(vietnameseLocale)
            }

            acronyms.forEach { acronym ->
                val pattern = Regex(
                    "(?<![\\p{L}\\p{N}])" + Regex.escape(acronym.lowercase(vietnameseLocale)) +
                        "(?![\\p{L}\\p{N}])",
                    RegexOption.IGNORE_CASE
                )
                result = pattern.replace(result) { acronym }
            }
        }
        // Number normalization must also run on sentence-case/mixed-case ASR output.
        return VietnameseNumberNormalizer.normalize(result)
    }
}
