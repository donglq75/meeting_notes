package com.donglq.meetingnote.sync

/**
 * Small process-local cache for already parsed remote metadata.
 *
 * Values are scoped by the caller to the OneDrive Vault and Vault-key fingerprint.
 * An entry is reusable only while the Graph eTag is unchanged. Missing eTags are
 * deliberately never cached. This cache is memory-only: it never writes decrypted
 * meeting metadata or Vault keys to disk.
 */
internal class EtagSnapshotCache<T>(private val maxEntries: Int = 512) {
    private data class Entry<T>(val revision: String, val value: T)

    private val entries = object : LinkedHashMap<String, Entry<T>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry<T>>?): Boolean =
            size > maxEntries
    }

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    @Synchronized
    fun get(key: String, revision: String?): T? {
        if (revision.isNullOrBlank()) return null
        val entry = entries[key] ?: return null
        if (entry.revision != revision) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: String, revision: String?, value: T) {
        if (revision.isNullOrBlank()) return
        entries[key] = Entry(revision, value)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    internal fun sizeForTest(): Int = entries.size
}
