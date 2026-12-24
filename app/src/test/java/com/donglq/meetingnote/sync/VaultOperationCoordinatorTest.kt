package com.donglq.meetingnote.sync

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
}
