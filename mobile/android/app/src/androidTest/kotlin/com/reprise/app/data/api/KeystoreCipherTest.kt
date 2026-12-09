package com.reprise.app.data.api

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException

class KeystoreCipherTest {
    private val alias = "reprise_test_key"

    @Test
    fun should_decryptWhatItEncrypted_when_roundTripped() {
        // Given
        val cipher = KeystoreCipher(alias)
        val plain = "refresh-token-123".toByteArray()

        // When
        val sealed = cipher.encrypt(plain)

        // Then
        assertFalse(sealed.contentEquals(plain))
        assertArrayEquals(plain, cipher.decrypt(sealed))
    }

    @Test
    fun should_decryptAcrossInstances_when_theKeyLivesInTheKeystore() {
        // Given: a second instance holds no key of its own, as after a process restart
        val sealed = KeystoreCipher(alias).encrypt("refresh-token-123".toByteArray())

        // When
        val plain = KeystoreCipher(alias).decrypt(sealed)

        // Then
        assertArrayEquals("refresh-token-123".toByteArray(), plain)
    }

    @Test
    fun should_refuse_when_theCiphertextWasTamperedWith() {
        // Given
        val cipher = KeystoreCipher(alias)
        val sealed = cipher.encrypt("refresh-token-123".toByteArray())
        sealed[sealed.size - 1] = (sealed[sealed.size - 1].toInt() xor 1).toByte()

        // When / Then
        assertThrows(GeneralSecurityException::class.java) { cipher.decrypt(sealed) }
    }
}
