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

    /**
     * Preserve the existing single-mutex semantics while exposing queue wait and
     * critical-section duration in the chronological sync diagnostics.
     */
    suspend fun <T> withMeasuredLock(
        operation: String,
        onDiagnostic: (String) -> Unit,
        block: suspend () -> T
    ): T {
        val requestedAt = System.nanoTime()
        mutex.lock()
        val acquiredAt = System.nanoTime()
        val waitMillis = ((acquiredAt - requestedAt) / 1_000_000L).coerceAtLeast(0L)
        runCatching { onDiagnostic("Vault lock [$operation]: waited ${waitMillis} ms.") }
        try {
            return block()
        } finally {
            val heldMillis = ((System.nanoTime() - acquiredAt) / 1_000_000L).coerceAtLeast(0L)
            runCatching { onDiagnostic("Vault lock [$operation]: held ${heldMillis} ms.") }
            mutex.unlock()
        }
    }

    /** Returns false when another top-level sync request already owns the gate. */
    fun tryAcquireActivityGate(): Boolean = activityGate.compareAndSet(false, true)

    /** Releases the top-level request gate from every success/failure/timeout path. */
    fun releaseActivityGate() {
        activityGate.set(false)
    }
}
