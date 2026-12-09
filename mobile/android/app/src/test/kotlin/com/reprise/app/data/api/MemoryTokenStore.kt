package com.reprise.app.data.api

/** A [TokenStore] with no persistence, for tests of the code that sits on top of one. */
class MemoryTokenStore(
    private var tokens: StoredTokens? = null,
) : TokenStore {
    override suspend fun read() = tokens

    override suspend fun write(tokens: StoredTokens) {
        this.tokens = tokens
    }

    override suspend fun clear() {
        tokens = null
    }
}
