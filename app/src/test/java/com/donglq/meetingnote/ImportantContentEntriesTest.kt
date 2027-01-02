package com.donglq.meetingnote

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportantContentEntriesTest {
    @Test
    fun countsRepeatedLinesWithoutLosingTheirOrder() {
        assertEquals(
            listOf(
                ImportantContentEntry("Kế hoạch", 0),
                ImportantContentEntry("Tiến độ", 0),
                ImportantContentEntry("Kế hoạch", 1),
                ImportantContentEntry("Kế hoạch", 2)
            ),
            buildImportantContentEntries("Kế hoạch\nTiến độ\nKế hoạch\nKế hoạch")
        )
    }

    @Test
    fun ignoresBlankLinesAndKeepsOriginalLineText() {
        assertEquals(
            listOf(
                ImportantContentEntry("  Nội dung  ", 0),
                ImportantContentEntry("Nội dung", 0)
            ),
            buildImportantContentEntries("\n  Nội dung  \n\nNội dung\n")
        )
    }

    @Test
    fun emptyInputProducesNoEntries() {
        assertEquals(emptyList<ImportantContentEntry>(), buildImportantContentEntries(""))
    }
}
