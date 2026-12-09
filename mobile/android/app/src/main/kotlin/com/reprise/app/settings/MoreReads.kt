package com.reprise.app.settings

import com.reprise.app.tools.GrantApi
import com.reprise.app.tools.InviteApi
import com.reprise.app.tools.TokenApi
import com.reprise.core.tools.InviteStatus
import com.reprise.core.tools.inviteStatus
import kotlinx.coroutines.CancellationException
import kotlin.time.Instant

/** What the More rows count; null is unknown, which is shown as nothing, never as zero. */
data class MoreCounts(
    val tokens: Int? = null,
    val assistants: Int? = null,
    val pendingInvites: Int? = null,
)

/** The three online-only lists behind the More rows, read for their counts. */
class MoreReads(
    private val tokens: TokenApi,
    private val grants: GrantApi,
    private val invites: InviteApi,
    private val clock: () -> Instant,
) {
    /** Each count stands alone: a refusal or no connection hides that one count and no other. */
    suspend fun read(admin: Boolean): MoreCounts =
        MoreCounts(
            tokens = count { tokens.list().size },
            assistants = count { grants.list().size },
            pendingInvites = if (admin) count { pending() } else null,
        )

    private suspend fun pending(): Int {
        val now = clock().toString()
        return invites.list().count { inviteStatus(it.expiresAt, it.acceptedAt, now) == InviteStatus.PENDING }
    }

    private suspend fun count(read: suspend () -> Int): Int? =
        try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
}
