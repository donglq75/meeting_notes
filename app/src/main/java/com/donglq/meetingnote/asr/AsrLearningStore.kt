package com.donglq.meetingnote.asr

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Private, device-local ASR correction memory.
 * Nothing in this store is uploaded or included in meeting/Vault sync.
 * A phrase is auto-applied only after the same correction is confirmed twice.
 */
internal object AsrLearningStore {
    private const val FILE_NAME = "learned_asr_phrases.json"
    private val lock = Any()

    data class LearnedPhrase(
        val source: String,
        val replacement: String,
        val confirmations: Int,
        val enabled: Boolean = true
    )

    fun load(context: Context): List<LearnedPhrase> = synchronized(lock) {
        readFile(fileFor(context))
    }

    fun recordCorrection(context: Context, source: String, replacement: String): List<LearnedPhrase> =
        synchronized(lock) {
            val from = source.trim()
            val to = replacement.trim()
            require(from.isNotBlank() && to.isNotBlank()) { "Cần nhập cả cụm ASR sai và cụm đúng." }
            require(from.length <= 160 && to.length <= 160) { "Mỗi cụm tối đa 160 ký tự." }
            require(!from.equals(to, ignoreCase = true)) { "Hai cụm đang giống nhau." }

            val file = fileFor(context)
            val current = readFile(file).toMutableList()
            val index = current.indexOfFirst { it.source.equals(from, ignoreCase = true) }
            if (index >= 0) {
                val old = current[index]
                current[index] = if (old.replacement.equals(to, ignoreCase = true)) {
                    old.copy(confirmations = (old.confirmations + 1).coerceAtMost(99), enabled = true)
                } else {
                    LearnedPhrase(from, to, confirmations = 1, enabled = true)
                }
            } else {
                current += LearnedPhrase(from, to, confirmations = 1)
            }
            writeFile(file, current)
            current.toList()
        }

    fun setEnabled(context: Context, source: String, enabled: Boolean): List<LearnedPhrase> =
        synchronized(lock) {
            val file = fileFor(context)
            val current = readFile(file).map {
                if (it.source.equals(source, ignoreCase = true)) it.copy(enabled = enabled) else it
            }
            writeFile(file, current)
            current
        }

    fun delete(context: Context, source: String): List<LearnedPhrase> = synchronized(lock) {
        val file = fileFor(context)
        val current = readFile(file).filterNot { it.source.equals(source, ignoreCase = true) }
        writeFile(file, current)
        current
    }

    fun apply(context: Context, input: String): String = applyConfirmed(input, load(context))

    internal fun applyConfirmed(input: String, phrases: List<LearnedPhrase>): String {
        var result = input
        phrases.asSequence()
            .filter { it.enabled && it.confirmations >= 2 && it.source.isNotBlank() }
            .sortedByDescending { it.source.length }
            .forEach { learned ->
                val pattern = Regex(
                    "(?<![\\p{L}\\p{N}])" + Regex.escape(learned.source) + "(?![\\p{L}\\p{N}])",
                    RegexOption.IGNORE_CASE
                )
                result = pattern.replace(result) { learned.replacement }
            }
        return result
    }

    private fun fileFor(context: Context): File =
        File(File(context.applicationContext.noBackupFilesDir, "asr_learning"), FILE_NAME)

    private fun readFile(file: File): List<LearnedPhrase> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val items = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val source = item.optString("source").trim()
                    val replacement = item.optString("replacement").trim()
                    if (source.isNotBlank() && replacement.isNotBlank()) {
                        add(LearnedPhrase(
                            source = source,
                            replacement = replacement,
                            confirmations = item.optInt("confirmations", 1).coerceAtLeast(1),
                            enabled = item.optBoolean("enabled", true)
                        ))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeFile(file: File, phrases: List<LearnedPhrase>) {
        file.parentFile?.mkdirs()
        val json = JSONArray()
        phrases.forEach { phrase ->
            json.put(JSONObject()
                .put("source", phrase.source)
                .put("replacement", phrase.replacement)
                .put("confirmations", phrase.confirmations)
                .put("enabled", phrase.enabled))
        }
        file.writeText(json.toString(), Charsets.UTF_8)
    }
}
