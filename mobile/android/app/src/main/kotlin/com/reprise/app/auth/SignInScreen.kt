package com.reprise.app.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reprise.app.R

/** Frame 01, with frame 02's failures. */
@Composable
fun SignInScreen(
    viewModel: AuthViewModel,
    onSignedIn: () -> Unit,
    onForgotPassword: () -> Unit,
    onCreateAccount: () -> Unit,
) {
    val state = viewModel.signInState
    val secondsLeft = rememberSecondsLeft(state.retryUntil, viewModel.now)
    val email = remember { FocusRequester() }
    val password = remember { FocusRequester() }
    FocusFirstError(state, mapOf(AuthField.EMAIL to email, AuthField.PASSWORD to password))
    val submit = { viewModel.signIn(onSignedIn) }

    AuthScaffold(top = 72.dp) {
        Column {
            Icon(
                painterResource(R.drawable.ic_brand),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.height(24.dp))
            Text("Sign in", style = MaterialTheme.typography.displayMedium)
            if (state.failure is AuthFailure.Rate) {
                RateLimitNotice(secondsLeft, Modifier.padding(top = 24.dp))
            } else {
                Text(
                    "Your training, on this phone, even without signal.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Spacer(Modifier.height(if (state.failure is AuthFailure.Rate) 24.dp else 40.dp))
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                AuthTextField(
                    value = viewModel.signInEmail,
                    onValueChange = { viewModel.signInEmail = it },
                    label = "Email",
                    error = state.fieldErrors[AuthField.EMAIL],
                    focusRequester = email,
                    contentType = ContentType.Username + ContentType.EmailAddress,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.fillMaxWidth(),
                )
                PasswordField(
                    value = viewModel.signInPassword,
                    onValueChange = { viewModel.signInPassword = it },
                    error = state.fieldErrors[AuthField.PASSWORD],
                    focusRequester = password,
                    contentType = ContentType.Password,
                    onDone = submit,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.CenterEnd) {
                TextButton(onClick = {
                    viewModel.openForgotPassword()
                    onForgotPassword()
                }) { Text("Forgot password?") }
            }
            Button(
                onClick = submit,
                enabled = !state.inFlight && secondsLeft == 0L,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Sign in") }
            FailureNotice(state.failure, Modifier.padding(top = 32.dp))
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(top = 40.dp),
        ) {
            Text(
                "New here? You need an invite from someone already on Reprise.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = onCreateAccount, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text("Create account")
            }
        }
    }
}

/** Moves focus to the first field in form order that a refusal named. */
@Composable
fun FocusFirstError(
    state: Submission,
    requesters: Map<AuthField, FocusRequester>,
) {
    LaunchedEffect(state.attempt) {
        state.fieldErrors.keys
            .minByOrNull { it.ordinal }
            ?.let { requesters[it]?.requestFocus() }
    }
}

/**
 * The signed-out screens' frame: edge to edge, clear of the system bars and the keyboard, and
 * scrollable, with the last child pushed to the bottom when the screen is tall enough. [onBack]
 * adds the frames' app bar with its "Back to sign in" arrow.
 */
@Composable
fun AuthScaffold(
    top: Dp,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
            val bar = if (onBack == null) 0.dp else 64.dp
            val bodyHeight = maxHeight - bar
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (onBack != null) {
                    Row(
                        Modifier.height(bar).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to sign in")
                        }
                    }
                }
                Column(
                    verticalArrangement = Arrangement.SpaceBetween,
                    modifier =
                        Modifier
                            .heightIn(min = bodyHeight)
                            .padding(start = 24.dp, end = 24.dp, top = top, bottom = 32.dp),
                    content = content,
                )
            }
        }
    }
}
