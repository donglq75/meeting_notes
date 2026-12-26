package com.donglq.meetingnote.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSyncEligibilityTest {
    @Test fun enabledForegroundActivityCanSync() {
        assertTrue(shouldRunAutoSync(enabled = true, foreground = true))
    }

    @Test fun disabledAutoSyncNeverRuns() {
        assertFalse(shouldRunAutoSync(enabled = false, foreground = true))
    }

    @Test fun backgroundActivityCannotStartOrContinueAutoSync() {
        assertFalse(shouldRunAutoSync(enabled = true, foreground = false))
    }

    @Test fun disabledBackgroundActivityCannotSync() {
        assertFalse(shouldRunAutoSync(enabled = false, foreground = false))
    }
}
