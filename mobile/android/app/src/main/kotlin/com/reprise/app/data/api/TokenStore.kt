package com.reprise.app.data.api

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import java.util.Base64

/** `accessToken` is null after a cold start: it lives in memory only, and the first 401 refreshes it. */
data class StoredTokens(
    val accessToken: String?,
    val refreshToken: String,
)

/** The client's only view of storage, a port so the client is tested with a plain object. */
interface TokenStore {
    suspend fun read(): StoredTokens?

    suspend fun write(tokens: StoredTokens)

    suspend fun clear()
}

/**
 * The refresh token is encrypted by [cipher] before it reaches DataStore; the access token never
 * leaves memory. A refresh token that no longer decrypts (the key was lost, the file was corrupted)
 * is treated as signed out and cleared, never a crash.
 */
class EncryptedTokenStore(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
) : TokenStore {
    @Volatile
    private var accessToken: String? = null

    override suspend fun read(): StoredTokens? {
        val encoded = store.data.first()[REFRESH_KEY] ?: return null
        val refresh =
            runCatching { String(cipher.decrypt(Base64.getDecoder().decode(encoded)), Charsets.UTF_8) }
                .getOrNull()
        if (refresh == null) {
            clear()
            return null
        }
        return StoredTokens(accessToken, refresh)
    }

    override suspend fun write(tokens: StoredTokens) {
        accessToken = tokens.accessToken
        val encrypted =
            Base64.getEncoder().encodeToString(
                cipher.encrypt(tokens.refreshToken.toByteArray(Charsets.UTF_8)),
            )
        store.edit { it[REFRESH_KEY] = encrypted }
    }

    override suspend fun clear() {
        accessToken = null
        store.edit { it.remove(REFRESH_KEY) }
    }

    private companion object {
        val REFRESH_KEY = stringPreferencesKey("refresh_token")
    }
}
