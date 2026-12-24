package com.donglq.meetingnote.sync

import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide coordination shared by the Activity entry points and Vault runtime.
 *
 * The activity gate prevents overlapping user/scheduler requests while the mutex
 * serializes every operation that actually touches the Vault. They are deliberately
 * separate: a rejected request must not queue behind a long-running catalog pass.
 */
internal object VaultOperationCoordinator {
    private val activityGate = AtomicBoolean(false)

    /** Serializes upload, import, restore, revision checks and Vault maintenance. */
    val mutex = Mutex()

    /** Returns false when another top-level sync request already owns the gate. */
    fun tryAcquireActivityGate(): Boolean = activityGate.compareAndSet(false, true)

    /** Releases the top-level request gate from every success/failure/timeout path. */
    fun releaseActivityGate() {
        activityGate.set(false)
    }
}
