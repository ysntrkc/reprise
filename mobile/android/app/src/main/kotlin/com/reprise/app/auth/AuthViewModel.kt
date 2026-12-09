package com.reprise.app.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * One form's request state. [attempt] moves on every refusal, so the screen re-runs its focus
 * effect even when the same field fails twice in a row.
 */
data class Submission(
    val inFlight: Boolean = false,
    val failure: AuthFailure? = null,
    val fieldErrors: Map<AuthField, String> = emptyMap(),
    /** Epoch millis the 429 lifts at. Absolute, so a phone asleep through it is released on waking. */
    val retryUntil: Long? = null,
    val attempt: Int = 0,
)

/**
 * The signed-out flow: sign in, create an account, ask for a reset link. The typed text lives here
 * rather than in saved instance state, so a password never reaches a saved-state bundle.
 */
class AuthViewModel(
    private val repository: AuthRepository,
    val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    var signInEmail by mutableStateOf("")
    var signInPassword by mutableStateOf("")
    var signInState by mutableStateOf(Submission())
        private set

    var inviteCode by mutableStateOf("")
    var displayName by mutableStateOf("")
    var registerEmail by mutableStateOf("")
    var registerPassword by mutableStateOf("")
    var registerState by mutableStateOf(Submission())
        private set

    var forgotEmail by mutableStateOf("")

    /** The email came from sign in, in memory only, never through a link. */
    var forgotEmailCarried by mutableStateOf(false)
        private set
    var forgotState by mutableStateOf(Submission())
        private set

    var currentPassword by mutableStateOf("")
    var newPassword by mutableStateOf("")
    var changeState by mutableStateOf(Submission())
        private set

    /** Where the reset link went; frame 05 shows only once the server accepted the request. */
    var resetSentTo by mutableStateOf<String?>(null)
        private set

    fun openForgotPassword() {
        forgotEmail = signInEmail.trim()
        forgotEmailCarried = forgotEmail.isNotEmpty()
        forgotState = Submission()
        resetSentTo = null
    }

    /** A fresh form each time: an earlier attempt's error is not this one's. */
    fun openChangePassword() {
        currentPassword = ""
        newPassword = ""
        changeState = Submission()
    }

    fun signIn(onSignedIn: () -> Unit) =
        submit(
            current = signInState,
            update = { signInState = it },
            invalid = validateSignIn(signInEmail, signInPassword),
            // Sign in shows only its own fields; any other field error falls back to the detail.
            fields = setOf(AuthField.EMAIL, AuthField.PASSWORD),
            call = { repository.signIn(signInEmail.trim(), signInPassword) },
            onDone = {
                // The view model outlives the session: nothing typed may wait for the next sign-out.
                signInPassword = ""
                onSignedIn()
            },
        )

    fun register(onSignedIn: () -> Unit) =
        submit(
            current = registerState,
            update = { registerState = it },
            invalid = validateRegister(inviteCode, displayName, registerEmail, registerPassword),
            fields = setOf(AuthField.INVITE_CODE, AuthField.DISPLAY_NAME, AuthField.EMAIL, AuthField.PASSWORD),
            call = {
                repository.register(registerEmail.trim(), registerPassword, displayName.trim(), inviteCode.trim())
            },
            onDone = {
                registerPassword = ""
                inviteCode = ""
                onSignedIn()
            },
        )

    /** Frame 09. Port of `web/src/routes/SettingsPasswordPage.tsx`. */
    fun changePassword(onChanged: () -> Unit) =
        submit(
            current = changeState,
            update = { changeState = it },
            invalid = validateChange(newPassword),
            fields = setOf(AuthField.NEW_PASSWORD),
            call = { repository.changePassword(currentPassword, newPassword) },
            onDone = {
                currentPassword = ""
                newPassword = ""
                onChanged()
            },
            // 403, never 401: a wrong current password must not read as an ended session.
            forbidden = AuthField.CURRENT_PASSWORD to "Current password is not right",
        )

    fun requestReset(onSent: () -> Unit) {
        val email = forgotEmail.trim()
        submit(
            current = forgotState,
            update = { forgotState = it },
            invalid = validateForgot(forgotEmail),
            fields = setOf(AuthField.EMAIL),
            call = { repository.forgotPassword(email) },
            onDone = {
                resetSentTo = email
                onSent()
            },
        )
    }

    /** "Send again" on frame 05: the same address, re-posted. */
    fun sendResetAgain() {
        val email = resetSentTo ?: return
        submit(
            forgotState,
            { forgotState = it },
            emptyMap(),
            setOf(AuthField.EMAIL),
            { repository.forgotPassword(email) },
        )
    }

    fun isWaiting(state: Submission) = state.retryUntil?.let { now() < it } == true

    private fun submit(
        current: Submission,
        update: (Submission) -> Unit,
        invalid: Map<AuthField, String>,
        fields: Set<AuthField>,
        call: suspend () -> Unit,
        onDone: () -> Unit = {},
        forbidden: Pair<AuthField, String>? = null,
    ) {
        if (current.inFlight || isWaiting(current)) return
        if (invalid.isNotEmpty()) {
            update(Submission(fieldErrors = invalid, attempt = current.attempt + 1))
            return
        }
        update(Submission(inFlight = true, attempt = current.attempt))
        viewModelScope.launch {
            try {
                call()
                update(Submission(attempt = current.attempt + 1))
                onDone()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                val failure = classifyAuthFailure(caught)
                update(
                    if (forbidden != null && failure is AuthFailure.Refused && failure.status == 403) {
                        Submission(fieldErrors = mapOf(forbidden), attempt = current.attempt + 1)
                    } else {
                        refused(failure, fields, current.attempt + 1)
                    },
                )
            }
        }
    }

    private fun refused(
        failure: AuthFailure,
        fields: Set<AuthField>,
        attempt: Int,
    ): Submission =
        when (failure) {
            is AuthFailure.Rate -> {
                Submission(failure = failure, retryUntil = now() + failure.retryAfterSeconds * 1_000, attempt = attempt)
            }

            AuthFailure.Network -> {
                Submission(failure = failure, attempt = attempt)
            }

            is AuthFailure.Refused -> {
                val shown = failure.fieldErrors.filter { error -> fields.any { it.wire == error.field } }
                val byField =
                    shown
                        .groupBy { error -> fields.first { it.wire == error.field } }
                        .mapValues { (_, errors) -> errors.first().message }
                Submission(failure = failure.copy(fieldErrors = shown), fieldErrors = byField, attempt = attempt)
            }
        }
}
