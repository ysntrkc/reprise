package com.reprise.app.auth

import com.reprise.app.data.api.ProblemException
import com.reprise.core.api.FieldError
import kotlin.math.max

/** The auth form fields, in the order they appear, under their wire names. */
enum class AuthField(
    val wire: String,
) {
    INVITE_CODE("inviteCode"),
    DISPLAY_NAME("displayName"),
    EMAIL("email"),
    PASSWORD("password"),
    CURRENT_PASSWORD("currentPassword"),
    NEW_PASSWORD("newPassword"),
}

sealed interface AuthFailure {
    data class Rate(
        val retryAfterSeconds: Long,
    ) : AuthFailure

    data object Network : AuthFailure

    data class Refused(
        val detail: String,
        val status: Int,
        val fieldErrors: List<FieldError>,
    ) : AuthFailure
}

/** Port of `classifyAuthFailure` in `web/src/features/auth/authFailure.ts`. */
fun classifyAuthFailure(caught: Throwable): AuthFailure {
    val problem = (caught as? ProblemException)?.problem ?: return AuthFailure.Network
    if (problem.status == 429) return AuthFailure.Rate(problem.retryAfterSeconds ?: 60)
    // A 5xx with neither a trace id nor a type came from a proxy, not the API: it never got through.
    if (problem.status >= 500 && problem.traceId == null && problem.type == null) return AuthFailure.Network
    return AuthFailure.Refused(problem.detail, problem.status, problem.errors)
}

// zod 3.25's `.email()` pattern, which the PWA validates with; ASCII-only case folding, as in JS.
private val EMAIL_SHAPE =
    Regex(
        "^(?!\\.)(?!.*\\.\\.)([A-Z0-9_'+\\-.]*)[A-Z0-9_+-]@([A-Z0-9][A-Z0-9\\-]*\\.)+[A-Z]{2,}$",
        RegexOption.IGNORE_CASE,
    )

private fun required(
    value: String,
    missing: String,
    limit: Int,
): String? {
    val trimmed = value.trim()
    return when {
        trimmed.isEmpty() -> missing
        trimmed.length > limit -> "Use at most $limit characters."
        else -> null
    }
}

private fun emailError(email: String): String? {
    val trimmed = email.trim()
    return when {
        trimmed.isEmpty() -> "Enter your email."
        !EMAIL_SHAPE.matches(trimmed) -> "Enter a valid email address."
        trimmed.length > 255 -> "Use at most 255 characters."
        else -> null
    }
}

/** Create and change only; sign in takes whatever password the account already has. */
fun newPasswordError(password: String): String? =
    when {
        password.length < 12 -> "Use at least 12 characters. This one has ${password.length}."
        password.length > 200 -> "Use at most 200 characters."
        password.isBlank() -> "Enter your password."
        else -> null
    }

private fun errorsOf(vararg checks: Pair<AuthField, String?>): Map<AuthField, String> =
    checks.mapNotNull { (field, error) -> error?.let { field to it } }.toMap()

fun validateSignIn(
    email: String,
    password: String,
): Map<AuthField, String> =
    errorsOf(
        AuthField.EMAIL to "Enter your email.".takeIf { email.isBlank() },
        AuthField.PASSWORD to "Enter your password.".takeIf { password.isBlank() },
    )

fun validateRegister(
    inviteCode: String,
    displayName: String,
    email: String,
    password: String,
): Map<AuthField, String> =
    errorsOf(
        AuthField.INVITE_CODE to required(inviteCode, "Enter your invite code.", 120),
        AuthField.DISPLAY_NAME to required(displayName, "Enter your display name.", 80),
        AuthField.EMAIL to emailError(email),
        AuthField.PASSWORD to newPasswordError(password),
    )

fun validateForgot(email: String): Map<AuthField, String> = errorsOf(AuthField.EMAIL to emailError(email))

fun timeText(seconds: Long): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

/** Whole seconds left, rounded up so the button is never released early. */
fun secondsUntil(
    deadlineMillis: Long,
    nowMillis: Long,
): Long = max(0, (deadlineMillis - nowMillis + 999) / 1_000)

/** Change password checks only the new one, as the PWA does; the server judges the current one. */
fun validateChange(newPassword: String) = errorsOf(AuthField.NEW_PASSWORD to newPasswordError(newPassword))
