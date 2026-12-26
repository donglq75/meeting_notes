package com.donglq.meetingnote.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class AsrLearningStoreTest {
    @Test
    fun doesNotAutoApplyUntilCorrectionIsConfirmedTwice() {
        val once = listOf(
            AsrLearningStore.LearnedPhrase("TIME CD", "Time City", confirmations = 1)
        )
        val twice = listOf(
            AsrLearningStore.LearnedPhrase("TIME CD", "Time City", confirmations = 2)
        )

        assertEquals("TIME CD hôm nay", AsrLearningStore.applyConfirmed("TIME CD hôm nay", once))
        assertEquals("Time City hôm nay", AsrLearningStore.applyConfirmed("TIME CD hôm nay", twice))
    }

    @Test
    fun appliesCaseInsensitivelyWithoutChangingPartOfAnotherWord() {
        val rules = listOf(
            AsrLearningStore.LearnedPhrase("long răn", "long run", confirmations = 2)
        )

        assertEquals(
            "Mình chạy long run, không phải răn.",
            AsrLearningStore.applyConfirmed("Mình chạy LONG RĂN, không phải răn.", rules)
        )
    }

    @Test
    fun learnedReplacementDoesNotBreakSentenceCasing() {
        val rules = listOf(
            AsrLearningStore.LearnedPhrase("TIME CD", "Time City", confirmations = 2)
        )
        val formatted = TranscriptTextFormatter.format("TIME CD VỚI KHOẢNG CÁCH.")
        assertEquals(
            "Time City với khoảng cách.",
            AsrLearningStore.applyConfirmed(formatted, rules)
        )
    }

    @Test
    fun disabledRuleIsNotApplied() {
        val rules = listOf(
            AsrLearningStore.LearnedPhrase("TIME CD", "Time City", confirmations = 3, enabled = false)
        )

        assertEquals("TIME CD", AsrLearningStore.applyConfirmed("TIME CD", rules))
    }
}
