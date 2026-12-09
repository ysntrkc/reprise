package com.reprise.app.auth

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.data.api.TokenStore
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.sync.SYNC_META_KEY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Long enough for one round trip on gym signal, short enough not to hold up an offline sign-out. */
private const val LOGOUT_TIMEOUT_MS = 5_000L

/**
 * Sign in, create an account, ask for a reset link, change the password and sign out. Port of
 * `web/src/features/auth/api.ts`, including its identity rule in [storeSession].
 */
class AuthRepository(
    private val db: RepriseDatabase,
    private val api: ApiClient,
    private val tokens: TokenStore,
    /** Schedules the periodic sync and starts one now; the app wires it to `SyncScheduler`. */
    private val onSignedIn: () -> Unit,
    /** Cancels every scheduled sync; the app wires it to `SyncScheduler.cancelAll`. */
    private val stopSync: () -> Unit,
    /** Runs the block once no sync run is in flight; the app wires it to `SyncEngine.whileIdle`. */
    private val whileSyncIdle: suspend (suspend () -> Unit) -> Unit = { it() },
    private val clearHeldAnswers: suspend () -> Unit = {},
) {
    /**
     * Port of `web/src/features/account/password.ts`. The server ends every session on a change,
     * this one included, so the same user signs straight in again: the identity rule keeps the
     * outbox and the mirror. That sign-in failing is not this call failing: the password did change,
     * and the next request signs the user out and asks for the new one.
     */
    suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
    ) {
        // Read first: the sign-in below replaces the row.
        val email = db.meta().get(SYNC_META_KEY)?.userEmail
        api.request(
            "PUT",
            "/users/me/password",
            buildJsonObject {
                put("currentPassword", currentPassword)
                put("newPassword", newPassword)
            },
        )
        if (email == null) return
        try {
            signIn(email, newPassword)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }

    /**
     * Revoke this phone's refresh family, best effort and briefly, so an offline sign-out is never
     * held up; then stop sync and delete everything. Sync stops first, and the wipe waits for
     * any run still in flight, so no run writes the old account back.
     */
    suspend fun signOut() {
        tokens.read()?.let { held ->
            withTimeoutOrNull(LOGOUT_TIMEOUT_MS) {
                try {
                    api.request("POST", "/auth/logout", buildJsonObject { put("refreshToken", held.refreshToken) })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                }
            }
        }
        stopSync()
        // A run already in flight finishes first: wiping under it would let it write the old account back.
        whileSyncIdle {
            withContext(Dispatchers.IO) { db.clearAllTables() }
            tokens.clear()
            clearHeldAnswers()
        }
    }

    suspend fun signIn(
        email: String,
        password: String,
    ) = storeSession(
        post(
            "/auth/login",
            buildJsonObject {
                put("email", email)
                put("password", password)
            },
        ),
    )

    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        inviteCode: String,
    ) = storeSession(
        post(
            "/auth/register",
            buildJsonObject {
                put("email", email)
                put("password", password)
                put("displayName", displayName)
                put("inviteCode", inviteCode)
            },
        ),
    )

    suspend fun forgotPassword(email: String) {
        api.unauthenticated("POST", "/auth/password/forgot", buildJsonObject { put("email", email) })
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private suspend fun post(
        path: String,
        body: JsonObject,
    ): JsonObject = api.unauthenticated("POST", path, body)!!.jsonObject

    /**
     * Everything in the database belongs to one person, and signing in is when that person can
     * change. Wipe unless the same user is *proved*: a wrong wipe costs a re-sync of data the server
     * still holds, a wrong keep shows one person's training to another and pushes their queued sets
     * under the new account. So an unknown id on either side counts as a different person. The
     * match is kept because a re-login after a refused refresh is how unsent gym sets survive.
     */
    private suspend fun storeSession(pair: JsonObject) {
        val incoming =
            (pair["user"] as? JsonObject)
                ?.get("id")
                ?.let { it as? JsonPrimitive }
                ?.takeIf { it.isString && it.content.isNotEmpty() }
                ?.content
        val stored =
            db
                .meta()
                .get(SYNC_META_KEY)
                ?.lastUserId
                ?.takeIf { it.isNotEmpty() }
        // Every table, so a table added later cannot be forgotten here: that would be the leak.
        // A missing incoming id differs from any stored one, so it wipes too.
        if (stored == null || stored != incoming) {
            withContext(Dispatchers.IO) { db.clearAllTables() }
            clearHeldAnswers()
        }

        tokens.write(
            StoredTokens(pair["accessToken"]!!.jsonPrimitive.content, pair["refreshToken"]!!.jsonPrimitive.content),
        )
        // After the wipe, never before: remembering first would hand the next sign-in a proof of
        // identity the wipe was meant to destroy.
        if (incoming != null) {
            val user = pair["user"] as JsonObject
            val existing = db.meta().get(SYNC_META_KEY) ?: MetaEntity(key = SYNC_META_KEY)
            db.meta().put(
                existing.copy(
                    lastUserId = incoming,
                    userEmail = user.text("email"),
                    userDisplayName = user.text("displayName"),
                ),
            )
        }
        onSignedIn()
    }
}
