package com.donglq.meetingnote.asr

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Conservative, fully offline Vietnamese spoken-number normalization.
 * Only converts a number phrase when a nearby unit/context makes its meaning clear.
 */
internal object VietnameseNumberNormalizer {
    private val words = setOf(
        "không", "mot", "một", "mốt", "hai", "ba", "bốn", "tư", "năm", "lăm", "sáu", "bảy",
        "tám", "chín", "mười", "mươi", "trăm", "nghìn", "ngàn", "triệu", "tỷ",
        "tỉ", "linh", "lẻ", "phẩy", "âm"
    )
    private val numberWord = Regex("(?i)^(không|một|mốt|hai|ba|bốn|tư|năm|lăm|sáu|bảy|tám|chín|mười|mươi|trăm|nghìn|ngàn|triệu|tỷ|tỉ|linh|lẻ|phẩy|âm)$")
    private val phrase = "(?:không|một|mốt|hai|ba|bốn|tư|năm|lăm|sáu|bảy|tám|chín|mười|mươi|trăm|nghìn|ngàn|triệu|tỷ|tỉ|linh|lẻ|phẩy|âm)(?:\\s+(?:không|một|mốt|hai|ba|bốn|tư|năm|lăm|sáu|bảy|tám|chín|mười|mươi|trăm|nghìn|ngàn|triệu|tỷ|tỉ|linh|lẻ|phẩy|âm)){0,18}"

    fun normalize(input: String): String {
        if (input.isBlank()) return input
        var text = normalizeDates(input)
        text = normalizeTimes(text)
        // Small offline domain vocabulary corrections for recurring ASR confusions.
        // Keep these phrase-scoped; do not rewrite unrelated words such as "răn" or "CD".
        text = Regex("(?i)\\blong\\s+(?:răn|văn)\\b").replace(text, "long run")
        text = Regex("(?i)\\btime\\s+cd\\b").replace(text, "Time City")
        // Normalize a clearly identified heart-rate zone label, including the
        // common spoken filler "ở" between "nhịp tim" and "zone hai".
        text = Regex("(?i)(nhịp\\s+tim)(?:\\s+ở)?\\s+(?:john|zone)\\s+(?:hai|2)").replace(text) { "${it.groupValues[1]} Zone 2:" }
        text = Regex("(?i)bit\\s+per\\s*min(?:ute|it)").replace(text, "bpm")
        text = normalizeWithSuffix(text, Regex("(?i)($phrase)\\s+đến\\s+($phrase)\\s*(?:bpm|beat\\s+per\\s*minute)")) { _, m ->
            val low = formatNumber(m.groupValues[1])
            val high = formatNumber(m.groupValues[2])
            if (low == m.groupValues[1] || high == m.groupValues[2]) m.value else "$low–$high bpm"
        }
        text = normalizeWithSuffix(text, Regex("(?i)($phrase)\\s*(phần\\s+trăm|%)")) { value, _ -> formatNumber(value) + "%" }
        text = normalizeWithSuffix(text, Regex("(?i)($phrase)\\s*(đồng|vnđ|vnd)")) { value, _ ->
            formatNumber(value) + " đồng"
        }
        text = normalizeWithSuffix(text, Regex("(?i)($phrase)\\s*(mét\\s+vuông|m2|m²)")) { value, _ ->
            formatNumber(value) + " m²"
        }
        text = normalizeWithSuffix(text, Regex("(?i)($phrase)\\s*(bpm|km|ki\\s*lô\\s*mét|ki-lô-mét|kilômét|kilomet|mét|cm|mm|kg|kilôgam|gam)")) { value, match ->
            val spokenUnit = match.groupValues[2].lowercase(Locale("vi", "VN"))
            val unit = if (spokenUnit == "km" || spokenUnit.contains("lô") || spokenUnit.startsWith("kilô") || spokenUnit == "kilomet") "km" else spokenUnit
            formatNumber(value) + " " + unit
        }
        text = text.replace(Regex("(?i)\\bbpm(?:\\s+bpm)+"), "bpm")
        return text.replace(Regex("[ \\t]{2,}"), " ").trim()
    }

    private fun normalizeDates(input: String): String {
        // Month is deliberately limited to 1..12 so the word "năm" cannot be
        // swallowed as the number five by the preceding greedy number phrase.
        val monthPhrase = "(?:một|hai|ba|bốn|tư|năm|sáu|bảy|tám|chín|mười(?:\\s+(?:một|hai))?)"
        val date = Regex("(?i)(ngày)\\s+($phrase)\\s+tháng\\s+($monthPhrase)(?:\\s+năm\\s+($phrase))?")
        return date.replace(input) { m ->
            val day = parseNumber(m.groupValues[2])?.toInt()
            val month = parseNumber(m.groupValues[3])?.toInt()
            val yearPhrase = m.groupValues[4]
            val year = if (yearPhrase.isNotBlank()) parseYear(yearPhrase) else null
            if (day == null || month == null || day !in 1..31 || month !in 1..12 ||
                (year != null && year !in 1..9999) || !validDate(day, month, year)) m.value
            else if (year == null) m.groupValues[1] + " " + "%02d/%02d".format(Locale.ROOT, day, month)
            else m.groupValues[1] + " " + "%02d/%02d/%04d".format(Locale.ROOT, day, month, year)
        }
    }

    /** Accepts both grouped Vietnamese years and digit-by-digit readings such as "hai không hai sáu". */
    private fun parseYear(raw: String): Int? {
        val tokens = raw.lowercase(Locale("vi", "VN")).trim().split(Regex("\\s+"))
        // Prefer digit-by-digit reading first. Parsing "hai không hai sáu"
        // as a cardinal number would incorrectly produce 8.
        if (tokens.size == 4) {
            val digits = tokens.map { smallDigit(it) }
            if (digits.all { it != null }) {
                return digits.joinToString("") { it.toString() }.toIntOrNull()
            }
        }
        val grouped = parseNumber(raw)?.toInt()
        return grouped?.takeIf { it in 1..9999 }
    }

    private fun validDate(day: Int, month: Int, year: Int?): Boolean {
        val lengths = intArrayOf(31, if (year == null) 29 else if (year % 400 == 0 || (year % 4 == 0 && year % 100 != 0)) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        return day <= lengths[month - 1]
    }

    private fun normalizeTimes(input: String): String {
        val time = Regex("(?i)($phrase)\\s+giờ(?:\\s+($phrase)\\s+phút)?")
        return time.replace(input) { m ->
            val hour = parseNumber(m.groupValues[1])?.toInt()
            val minute = if (m.groupValues[2].isNotBlank()) parseNumber(m.groupValues[2])?.toInt() else 0
            if (hour == null || minute == null || hour !in 0..23 || minute !in 0..59) m.value
            else "%02d:%02d".format(Locale.ROOT, hour, minute)
        }
    }

    private fun normalizeWithSuffix(input: String, regex: Regex, render: (String, MatchResult) -> String): String =
        regex.replace(input) { m ->
            val parsed = parseNumber(m.groupValues[1])
            if (parsed == null || parsed < 0.0) m.value else render(m.groupValues[1], m)
        }

    private fun formatRaw(value: Double): String {
        if (value % 1.0 == 0.0) return value.toLong().toString()
        return value.toString().replace('.', ',')
    }

    private fun formatNumber(raw: String): String {
        val value = parseNumber(raw) ?: return raw
        val symbols = DecimalFormatSymbols(Locale("vi", "VN")).apply { groupingSeparator = '.'; decimalSeparator = ',' }
        return DecimalFormat("#,##0.###", symbols).format(value)
    }

    private fun parseNumber(raw: String): Double? {
        val tokens = raw.lowercase(Locale("vi", "VN")).trim().split(Regex("\\s+"))
        if (tokens.isEmpty() || tokens.any { !numberWord.matches(it) }) return null
        val decimalAt = tokens.indexOf("phẩy")
        if (decimalAt >= 0) {
            if (decimalAt == 0 || decimalAt == tokens.lastIndex) return null
            val whole = parseInteger(tokens.take(decimalAt)) ?: return null
            val fractionalTokens = tokens.drop(decimalAt + 1)
            // Speakers may read decimal digits individually ("hai lăm" = 25),
            // or as a grouped number ("hai mươi lăm" = 25). Preserve both forms.
            val fractionalText = if ("mươi" in fractionalTokens) {
                val grouped = parseInteger(fractionalTokens) ?: return null
                if (grouped !in 0L..99L) return null
                grouped.toString()
            } else {
                fractionalTokens.map { smallDigit(it) ?: return null }.joinToString("")
            }
            return (whole.toString() + "." + fractionalText).toDoubleOrNull()
        }
        val negative = tokens.firstOrNull() == "âm"
        val body = if (negative) tokens.drop(1) else tokens
        val value = parseInteger(body) ?: return null
        return if (negative) -value.toDouble() else value.toDouble()
    }

    private fun parseInteger(tokens: List<String>): Long? {
        if (tokens.isEmpty()) return null
        // In conversational Vietnamese, speakers often omit "mươi" after
        // "trăm" (for example, "một trăm hai chín" = 129). Restore it
        // between the tens and ones words, but do not alter scale groups.
        val expandedTokens = mutableListOf<String>()
        var tokenIndex = 0
        while (tokenIndex < tokens.size) {
            val token = tokens[tokenIndex]
            expandedTokens += token
            if (token == "trăm" && tokenIndex + 2 < tokens.size) {
                val tens = tokens[tokenIndex + 1]
                val ones = tokens[tokenIndex + 2]
                val followingScale = tokens.getOrNull(tokenIndex + 3)
                if (tens != "không" && smallDigit(tens) != null &&
                    smallDigit(ones) != null &&
                    (followingScale == null || followingScale !in setOf("trăm", "nghìn", "ngàn", "triệu", "tỷ", "tỉ"))
                ) {
                    expandedTokens += tens
                    expandedTokens += "mươi"
                    expandedTokens += ones
                    tokenIndex += 3
                    continue
                }
            }
            tokenIndex++
        }
        var total = 0L
        var group = 0L
        var current = 0L
        for (token in expandedTokens) {
            when (token) {
                "không" -> current = 0
                "một" -> current = if (current == 20L) 21 else current + 1
                "mốt" -> current = if (current == 20L) 21 else return null
                "hai" -> current += 2
                "ba" -> current += 3
                "bốn", "tư" -> current += 4
                "năm", "lăm" -> current += 5
                "sáu" -> current += 6
                "bảy" -> current += 7
                "tám" -> current += 8
                "chín" -> current += 9
                "mười" -> current = if (current >= 100L) (current / 100L) * 100L + 10L else if (current == 0L) 10L else current + 10L
                "mươi" -> current = if (current >= 100L) (current / 100L) * 100L + (current % 100L) * 10L else if (current == 0L) 10L else current * 10L
                "trăm" -> current *= 100
                "linh", "lẻ" -> Unit
                "nghìn", "ngàn", "triệu", "tỷ", "tỉ" -> {
                    val scale = when (token) {
                        "nghìn", "ngàn" -> 1_000L
                        "triệu" -> 1_000_000L
                        else -> 1_000_000_000L
                    }
                    group += current
                    total = Math.addExact(total, Math.multiplyExact(if (group == 0L) 1L else group, scale))
                    group = 0
                    current = 0
                }
                else -> return null
            }
        }
        return runCatching { Math.addExact(total, Math.addExact(group, current)) }.getOrNull()
    }

    private fun smallDigit(word: String): Int? = when (word) {
        "không" -> 0; "một" -> 1; "hai" -> 2; "ba" -> 3; "bốn", "tư" -> 4
        "năm", "lăm" -> 5; "sáu" -> 6; "bảy" -> 7; "tám" -> 8; "chín" -> 9
        else -> null
    }
}
