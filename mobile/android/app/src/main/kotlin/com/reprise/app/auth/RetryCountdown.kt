package com.reprise.app.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

const val RATE_LIMIT_ANNOUNCEMENT = "Too many attempts. Please wait before trying again."
const val COULD_NOT_CONNECT = "Could not connect. Check your connection and try again."

/**
 * Seconds until [deadline], re-read from the wall clock every second rather than counted down, so a
 * phone that slept through the wait is released the moment it wakes. Port of `useRetryCountdown`.
 */
@Composable
fun rememberSecondsLeft(
    deadline: Long?,
    now: () -> Long,
): Long {
    val seconds by produceState(deadline?.let { secondsUntil(it, now()) } ?: 0L, deadline) {
        value = deadline?.let { secondsUntil(it, now()) } ?: 0L
        while (value > 0) {
            delay(1_000)
            value = secondsUntil(deadline!!, now())
        }
    }
    return seconds
}

/** The frames' notice: a rounded tinted block with a leading icon. */
@Composable
fun Notice(
    icon: ImageVector,
    isError: Boolean,
    modifier: Modifier = Modifier,
    iconTint: Color? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (isError) colors.errorContainer else colors.surfaceContainerHigh
    val foreground = if (isError) colors.onErrorContainer else colors.onSurface
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth().background(background, RoundedCornerShape(16.dp)).padding(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = iconTint ?: if (isError) foreground else colors.onSurfaceVariant)
        CompositionLocalProvider(LocalContentColor provides foreground) {
            content()
        }
    }
}

/**
 * The 429 countdown. Announced once when it appears: the live region carries a sentence that does
 * not change, and the ticking digits are hidden from accessibility services.
 */
@Composable
fun RateLimitNotice(
    secondsLeft: Long,
    modifier: Modifier = Modifier,
) {
    if (secondsLeft <= 0) return
    Notice(
        icon = Icons.Rounded.Timer,
        isError = true,
        modifier =
            modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = RATE_LIMIT_ANNOUNCEMENT
            },
    ) {
        Text(
            "Too many attempts. Try again in ${timeText(secondsLeft)}.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { hideFromAccessibility() },
        )
    }
}

/** Everything but the countdown: the network line, or the server's detail when no field shows it. */
@Composable
fun FailureNotice(
    failure: AuthFailure?,
    modifier: Modifier = Modifier,
) {
    val alert = modifier.semantics { liveRegion = LiveRegionMode.Assertive }
    when (failure) {
        AuthFailure.Network -> {
            Notice(Icons.Rounded.CloudOff, isError = false, modifier = alert) {
                Text(COULD_NOT_CONNECT, style = MaterialTheme.typography.bodyMedium)
            }
        }

        is AuthFailure.Refused -> {
            if (failure.fieldErrors.isEmpty()) {
                Notice(Icons.Rounded.Error, isError = true, modifier = alert) {
                    Text(failure.detail, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        is AuthFailure.Rate, null -> {}
    }
}
