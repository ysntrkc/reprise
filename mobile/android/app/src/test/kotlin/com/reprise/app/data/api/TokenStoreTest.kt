package com.reprise.app.data.api

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TokenStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Reverses the bytes: enough to prove the store never writes the plain token. */
    private class FakeCipher : SecretCipher {
        var broken = false

        override fun encrypt(plain: ByteArray) = plain.reversedArray()

        override fun decrypt(sealed: ByteArray): ByteArray {
            check(!broken) { "key lost" }
            return sealed.reversedArray()
        }
    }

    private val cipher = FakeCipher()

    // One DataStore per file; a second store over it plays the part of a cold start.
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(produceFile = { folder.root.resolve("tokens.preferences_pb") })
    }

    private fun store() = EncryptedTokenStore(dataStore, cipher)

    @Test
    fun should_returnWhatWasWritten_when_readBack() =
        runTest {
            // Given
            val store = store()

            // When
            store.write(StoredTokens("access-1", "refresh-1"))

            // Then
            assertEquals(StoredTokens("access-1", "refresh-1"), store.read())
        }

    @Test
    fun should_keepTheAccessTokenInMemoryOnly_when_theStoreIsReopened() =
        runTest {
            // Given
            store().write(StoredTokens("access-1", "refresh-1"))

            // When: a new store over the same file is a cold start
            val reopened = store().read()

            // Then
            assertEquals(StoredTokens(null, "refresh-1"), reopened)
        }

    @Test
    fun should_neverWriteThePlainRefreshToken_when_persisting() =
        runTest {
            // Given
            store().write(StoredTokens("access-1", "refresh-secret"))

            // When
            val onDisk = folder.root.resolve("tokens.preferences_pb").readBytes()

            // Then
            assertFalse(String(onDisk, Charsets.ISO_8859_1).contains("refresh-secret"))
        }

    @Test
    fun should_forgetEverything_when_cleared() =
        runTest {
            // Given
            val store = store()
            store.write(StoredTokens("access-1", "refresh-1"))

            // When
            store.clear()

            // Then
            assertNull(store.read())
            assertNull(store().read())
        }

    @Test
    fun should_treatTheStoreAsSignedOutAndClearIt_when_theCiphertextCannotBeDecrypted() =
        runTest {
            // Given
            val store = store()
            store.write(StoredTokens("access-1", "refresh-1"))
            cipher.broken = true

            // When
            val read = store.read()

            // Then: no crash, and the unusable value is gone
            assertNull(read)
            cipher.broken = false
            assertNull(store.read())
        }
}
