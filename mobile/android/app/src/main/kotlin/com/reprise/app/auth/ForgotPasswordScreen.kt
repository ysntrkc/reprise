package com.reprise.app.auth

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** Frame 04. */
@Composable
fun ForgotPasswordScreen(
    viewModel: AuthViewModel,
    onSent: () -> Unit,
    onBack: () -> Unit,
) {
    val state = viewModel.forgotState
    val secondsLeft = rememberSecondsLeft(state.retryUntil, viewModel.now)
    val email = remember { FocusRequester() }
    FocusFirstError(state, mapOf(AuthField.EMAIL to email))
    val submit = { viewModel.requestReset(onSent) }

    AuthScaffold(top = 8.dp, onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Column {
                Text("Forgot password", style = MaterialTheme.typography.headlineLarge)
                Text(
                    "Enter your email and we’ll send a link to choose a new password.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            AuthTextField(
                value = viewModel.forgotEmail,
                onValueChange = { viewModel.forgotEmail = it },
                label = "Email",
                error = state.fieldErrors[AuthField.EMAIL],
                focusRequester = email,
                contentType = ContentType.EmailAddress,
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Done,
                support = "Carried over from sign in.".takeIf { viewModel.forgotEmailCarried },
                onDone = submit,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = submit,
                enabled = !state.inFlight && secondsLeft == 0L,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Send reset link") }
            RateLimitNotice(secondsLeft)
            FailureNotice(state.failure)
            Notice(Icons.Rounded.OpenInBrowser, isError = false) {
                Text(
                    "The link opens in your browser. Choose the new password there, then sign in here with it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** Frame 05: shown only after the server accepted the request. */
@Composable
fun ResetLinkSentScreen(
    viewModel: AuthViewModel,
    onBack: () -> Unit,
) {
    val state = viewModel.forgotState
    val secondsLeft = rememberSecondsLeft(state.retryUntil, viewModel.now)
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme

    AuthScaffold(top = 8.dp, onBack = onBack) {
        Column {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .padding(top = 40.dp, bottom = 32.dp)
                        .size(96.dp)
                        .background(colors.primaryContainer, RoundedCornerShape(32.dp)),
            ) {
                Icon(
                    Icons.Rounded.MarkEmailRead,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(48.dp),
                )
            }
            Text("Check your email", style = MaterialTheme.typography.headlineLarge)
            Text(
                "If an account uses this email, we’ll send a reset link. Check your inbox, and the spam folder. The link works once.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 40.dp)) {
            RateLimitNotice(secondsLeft)
            FailureNotice(state.failure)
            FilledTonalButton(
                onClick = {
                    // The user's own mail app, chosen by Android. None installed: the button does nothing.
                    val inbox =
                        Intent
                            .makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(inbox)
                    } catch (_: ActivityNotFoundException) {
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Icon(Icons.Rounded.Mail, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text("Open email app")
            }
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Back to sign in") }
            TextButton(
                onClick = viewModel::sendResetAgain,
                enabled = !state.inFlight && secondsLeft == 0L,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text("Send again") }
        }
    }
}
