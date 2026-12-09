package com.reprise.core.tools

import com.reprise.core.parseMillis

/*
 * The invite list's status and link, ported from the web's `features/invite/status.ts`.
 * Times are ISO instants; [now] is injected so the expiry boundary is testable.
 */

enum class InviteStatus { PENDING, ACCEPTED, EXPIRED }

/** Accepted wins over expired: a used invite stays used after its date passes. */
fun inviteStatus(
    expiresAt: String?,
    acceptedAt: String?,
    now: String,
): InviteStatus =
    when {
        acceptedAt != null -> InviteStatus.ACCEPTED

        // An unparseable expiry is NaN, which compares false, so it stays pending as it does on the web.
        expiresAt != null && parseMillis(expiresAt) <= parseMillis(now) -> InviteStatus.EXPIRED

        else -> InviteStatus.PENDING
    }

/** The code goes after `#`, so it is read by the page and never sent to a server or its logs. */
fun inviteLink(
    origin: String,
    code: String,
): String = "$origin/register#code=$code"
