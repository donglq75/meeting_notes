package com.donglq.meetingnote.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultCryptoTest {
    @Test fun recoveryKeyRoundTripsVaultKey() {
        val vault = VaultCrypto.createVault()
        val wrapped = VaultCrypto.wrapDataKey(vault.dataKey, vault.recoveryKey)
        assertArrayEquals(vault.dataKey, VaultCrypto.unwrapDataKey(wrapped, vault.recoveryKey))
    }

    @Test fun objectRoundTripsAndUsesRandomNonce() {
        val vault = VaultCrypto.createVault()
        val data = "nội dung cuộc họp".toByteArray()
        val aad = "session/object/0".toByteArray()
        val first = VaultCrypto.encryptObject(vault.dataKey, data, aad)
        val second = VaultCrypto.encryptObject(vault.dataKey, data, aad)
        assertArrayEquals(data, VaultCrypto.decryptObject(vault.dataKey, first, aad))
        assertNotEquals(first.toList(), second.toList())
    }

    @Test fun modifiedCiphertextIsRejected() {
        val vault = VaultCrypto.createVault()
        val encrypted = VaultCrypto.encryptObject(vault.dataKey, byteArrayOf(1, 2, 3), byteArrayOf(9))
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertThrows(SecurityException::class.java) {
            VaultCrypto.decryptObject(vault.dataKey, encrypted, byteArrayOf(9))
        }
    }

    @Test fun wrongAssociatedDataIsRejected() {
        val vault = VaultCrypto.createVault()
        val encrypted = VaultCrypto.encryptObject(vault.dataKey, byteArrayOf(7), "object-A".toByteArray())
        assertThrows(SecurityException::class.java) {
            VaultCrypto.decryptObject(vault.dataKey, encrypted, "object-B".toByteArray())
        }
    }

    @Test fun damagedRecoveryKeyIsRejected() {
        val vault = VaultCrypto.createVault()
        val damaged = vault.recoveryKey.dropLast(1) + if (vault.recoveryKey.last() == 'A') "B" else "A"
        assertThrows(IllegalArgumentException::class.java) {
            VaultCrypto.wrapDataKey(vault.dataKey, damaged)
        }
    }
}
