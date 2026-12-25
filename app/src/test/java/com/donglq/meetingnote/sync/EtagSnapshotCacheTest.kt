package com.donglq.meetingnote.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EtagSnapshotCacheTest {
    @Test fun unchangedRevisionReturnsCachedValue() {
        val cache = EtagSnapshotCache<String>()
        cache.put("manifest-1", "etag-a", "parsed")
        assertEquals("parsed", cache.get("manifest-1", "etag-a"))
    }

    @Test fun changedRevisionInvalidatesOldValue() {
        val cache = EtagSnapshotCache<String>()
        cache.put("manifest-1", "etag-a", "old")
        assertNull(cache.get("manifest-1", "etag-b"))
        assertEquals(0, cache.sizeForTest())
        cache.put("manifest-1", "etag-b", "new")
        assertEquals("new", cache.get("manifest-1", "etag-b"))
    }

    @Test fun missingRevisionIsNeverReadOrWritten() {
        val cache = EtagSnapshotCache<String>()
        cache.put("manifest-1", null, "uncertain")
        assertNull(cache.get("manifest-1", null))
        assertEquals(0, cache.sizeForTest())
    }

    @Test fun cacheIsBoundedAndEvictsLeastRecentlyUsedEntry() {
        val cache = EtagSnapshotCache<String>(maxEntries = 2)
        cache.put("a", "1", "A")
        cache.put("b", "1", "B")
        assertEquals("A", cache.get("a", "1")) // make A most recently used
        cache.put("c", "1", "C")
        assertEquals("A", cache.get("a", "1"))
        assertNull(cache.get("b", "1"))
        assertEquals("C", cache.get("c", "1"))
        assertEquals(2, cache.sizeForTest())
    }

    @Test fun clearDropsAllCachedEntries() {
        val cache = EtagSnapshotCache<String>()
        cache.put("a", "1", "A")
        cache.clear()
        assertNull(cache.get("a", "1"))
        assertEquals(0, cache.sizeForTest())
    }
}
