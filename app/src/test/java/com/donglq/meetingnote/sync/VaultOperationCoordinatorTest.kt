package com.donglq.meetingnote.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultOperationCoordinatorTest {
    @Test
    fun allowsOnlyOneTopLevelOperationAndCanBeReleased() {
        assertTrue(VaultOperationCoordinator.tryAcquireActivityGate())
        try {
            assertFalse(VaultOperationCoordinator.tryAcquireActivityGate())
        } finally {
            VaultOperationCoordinator.releaseActivityGate()
        }

        assertTrue(VaultOperationCoordinator.tryAcquireActivityGate())
        VaultOperationCoordinator.releaseActivityGate()
    }
    @Test
    fun measuredLockReportsWaitAndHoldAndReleasesAfterFailure() = runBlocking {
        val diagnostics = mutableListOf<String>()
        runCatching {
            VaultOperationCoordinator.withMeasuredLock("failing-operation", diagnostics::add) {
                error("expected test failure")
            }
        }
        val result = VaultOperationCoordinator.withMeasuredLock("next-operation", diagnostics::add) {
            "completed"
        }
        assertEquals("completed", result)
        assertTrue(diagnostics.any { it.contains("Vault lock [failing-operation]: waited") })
        assertTrue(diagnostics.any { it.contains("Vault lock [failing-operation]: held") })
        assertTrue(diagnostics.any { it.contains("Vault lock [next-operation]: held") })
    }

    @Test
    fun secondOperationWaitIsReportedWhileFirstOwnsVaultLock() = runBlocking {
        val diagnostics = mutableListOf<String>()
        val firstAcquired = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val first = launch {
            VaultOperationCoordinator.withMeasuredLock("first", diagnostics::add) {
                firstAcquired.complete(Unit)
                releaseFirst.await()
            }
        }
        firstAcquired.await()
        val second = launch {
            VaultOperationCoordinator.withMeasuredLock("second", diagnostics::add) { Unit }
        }
        delay(20)
        releaseFirst.complete(Unit)
        first.join()
        second.join()
        assertTrue(diagnostics.any { it.contains("Vault lock [second]: waited") })
    }

}
