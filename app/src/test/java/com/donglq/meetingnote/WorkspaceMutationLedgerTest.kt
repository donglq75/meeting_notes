package com.donglq.meetingnote

import org.json.JSONArray
import org.json.JSONObject
import com.donglq.meetingnote.sync.reusableAudioChunkIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class WorkspaceMutationLedgerTest {
    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun event(
        id: String,
        kind: String,
        operation: String,
        occurredAt: Long,
        payload: JSONObject? = null,
        transcript: String = ""
    ) = JSONObject()
        .put("eventId", "event-$id-$occurredAt")
        .put("itemKey", "$kind:$id")
        .put("kind", kind)
        .put("operation", operation)
        .put("clock", occurredAt)
        .put("deviceId", "test-device")
        .put("occurredAt", occurredAt)
        .put("transcriptFingerprint", transcript)
        .apply { if (payload != null) put("payload", payload) }

    @Test
    fun audioChunksAreReusedOnlyWhenFingerprintAndEveryReferenceMatch() {
        val available = setOf("c_one", "c_two", "c_orphan")
        assertEquals(
            listOf("c_one", "c_two"),
            reusableAudioChunkIds("audio-hash", "audio-hash", listOf("c_one", "c_two"), 2, available)
        )
        assertTrue(
            reusableAudioChunkIds("old-hash", "new-hash", listOf("c_one", "c_two"), 2, available) == null
        )
        assertTrue(
            reusableAudioChunkIds("audio-hash", "audio-hash", listOf("c_one", "missing"), 2, available) == null
        )
        assertTrue(
            reusableAudioChunkIds("audio-hash", "audio-hash", listOf("c_one"), 2, available) == null
        )
    }

    @Test
    fun latestMutationWinsForSameHighlight() {
        val old = event(
            "h1", "highlight", "upsert", 10,
            JSONObject().put("id", "h1").put("start", 0).put("end", 3).put("colorHex", "#ff0000"),
            hash("abc")
        )
        val newer = event(
            "h1", "highlight", "upsert", 20,
            JSONObject().put("id", "h1").put("start", 0).put("end", 3).put("colorHex", "#0000ff"),
            hash("abc")
        )
        val merged = WorkspaceMutationLedger.apply(
            MeetingWorkspace(transcriptHighlights = listOf(TranscriptHighlight(0, 3, "#ff0000", "h1"))),
            JSONArray().put(old).put(newer),
            "abc"
        )
        assertEquals("#0000ff", merged.transcriptHighlights.single().colorHex)
    }

    @Test
    fun highlightIsNotAppliedToDifferentTranscript() {
        val add = event(
            "h2", "highlight", "upsert", 20,
            JSONObject().put("id", "h2").put("start", 0).put("end", 3).put("colorHex", "#00ff00"),
            hash("old transcript")
        )
        val events = JSONArray().put(add)
        val hidden = WorkspaceMutationLedger.apply(MeetingWorkspace(), events, "new transcript")
        assertTrue(hidden.transcriptHighlights.isEmpty())

        val restored = WorkspaceMutationLedger.apply(MeetingWorkspace(), events, "old transcript")
        assertEquals("h2", restored.transcriptHighlights.single().id)
    }

    @Test
    fun deletionRemovesItemAndKeepsTombstone() {
        val delete = event("t1", "timed", "delete", 30)
        val merged = WorkspaceMutationLedger.apply(
            MeetingWorkspace(timedNotes = listOf(TimedMeetingNote(100, "old", "t1"))),
            JSONArray().put(delete),
            ""
        )
        assertTrue(merged.timedNotes.isEmpty())
        assertTrue("t1" in merged.deletedAnnotationIds)
    }

    @Test
    fun independentItemsAreBothRetained() {
        val first = event(
            "t1", "timed", "upsert", 10,
            JSONObject().put("id", "t1").put("timestampMs", 100).put("text", "A")
        )
        val second = event(
            "t2", "timed", "upsert", 11,
            JSONObject().put("id", "t2").put("timestampMs", 200).put("text", "B")
        )
        val merged = WorkspaceMutationLedger.apply(MeetingWorkspace(), JSONArray().put(first).put(second), "")
        assertEquals(setOf("t1", "t2"), merged.timedNotes.map { it.id }.toSet())
    }

    @Test
    fun replacingPartsOfLongHighlightDeletesOldRangeAndSyncsNewColor() {
        val transcriptHash = hash("one two three four five six seven eight nine ten")
        val history = JSONArray()
            // First swipe removes the original long highlight.
            .put(event("old-long", "highlight", "delete", 10, transcript = transcriptHash))
            // The untouched portions are retained as separate highlight items.
            .put(event("left", "highlight", "upsert", 11,
                JSONObject().put("id", "left").put("start", 0).put("end", 4).put("colorHex", "#ffff00"), transcriptHash))
            .put(event("middle", "highlight", "upsert", 12,
                JSONObject().put("id", "middle").put("start", 9).put("end", 13).put("colorHex", "#ffff00"), transcriptHash))
            .put(event("right", "highlight", "upsert", 13,
                JSONObject().put("id", "right").put("start", 18).put("end", 24).put("colorHex", "#ffff00"), transcriptHash))
            // Second swipe paints the selected two-word span with the new color.
            .put(event("new-color", "highlight", "upsert", 14,
                JSONObject().put("id", "new-color").put("start", 5).put("end", 8).put("colorHex", "#00aaff"), transcriptHash))

        val original = MeetingWorkspace(
            transcriptHighlights = listOf(TranscriptHighlight(0, 24, "#ffff00", "old-long"))
        )
        val merged = WorkspaceMutationLedger.apply(
            original, history, "one two three four five six seven eight nine ten"
        )

        assertEquals(setOf("left", "middle", "right", "new-color"), merged.transcriptHighlights.map { it.id }.toSet())
        assertEquals("#00aaff", merged.transcriptHighlights.single { it.id == "new-color" }.colorHex)
        assertTrue(merged.transcriptHighlights.none { it.id == "old-long" })
    }
}
