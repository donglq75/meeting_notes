package com.donglq.meetingnote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-lifetime coroutine scope for ASR work.
 *
 * This intentionally outlives an Activity/Compose instance so configuration
 * changes or Activity recreation do not cancel an active transcription.
 */
internal object AsrProcessScope {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}
