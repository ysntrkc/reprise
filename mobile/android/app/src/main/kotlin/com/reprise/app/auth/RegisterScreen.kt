package com.reprise.app.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.KeyOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

const val INVITE_HELP = "Check the code, and use the email it was sent to. If it still fails, ask for a new invite."

/** Frame 03. */
@Composable
fun RegisterScreen(
    viewModel: AuthViewModel,
    onSignedIn: () -> Unit,
    onBack: () -> Unit,
) {
    val state = viewModel.registerState
    val secondsLeft = rememberSecondsLeft(state.retryUntil, viewModel.now)
    val requesters = remember { AuthField.entries.associateWith { FocusRequester() } }
    FocusFirstError(state, requesters)
    val submit = { viewModel.register(onSignedIn) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    AuthScaffold(top = 8.dp, onBack = onBack) {
        Column {
            Text("Create account", style = MaterialTheme.typography.headlineLarge)
            Text(
                "Reprise is invite-only. Use the code from the person who invited you.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                AuthTextField(
                    value = viewModel.inviteCode,
                    onValueChange = { viewModel.inviteCode = it },
                    label = "Invite code",
                    error = state.fieldErrors[AuthField.INVITE_CODE],
                    focusRequester = requesters.getValue(AuthField.INVITE_CODE),
                    contentType = null,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, letterSpacing = 1.sp),
                    trailing = {
                        IconButton(onClick = {
                            scope.launch {
                                clipboard
                                    .getClipEntry()
                                    ?.clipData
                                    ?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(
                                        0,
                                    )?.text
                                    ?.let {
                                        viewModel.inviteCode = it.toString()
                                    }
                            }
                        }) { Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste invite code") }
                    },
                )
                AuthTextField(
                    value = viewModel.displayName,
                    onValueChange = { viewModel.displayName = it },
                    label = "Display name",
                    error = state.fieldErrors[AuthField.DISPLAY_NAME],
                    focusRequester = requesters.getValue(AuthField.DISPLAY_NAME),
                    contentType = null,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                    capitalization = KeyboardCapitalization.Words,
                    modifier = Modifier.fillMaxWidth(),
                )
                AuthTextField(
                    value = viewModel.registerEmail,
                    onValueChange = { viewModel.registerEmail = it },
                    label = "Email",
                    error = state.fieldErrors[AuthField.EMAIL],
                    focusRequester = requesters.getValue(AuthField.EMAIL),
                    contentType = ContentType.EmailAddress + ContentType.NewUsername,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.fillMaxWidth(),
                )
                PasswordField(
                    value = viewModel.registerPassword,
                    onValueChange = { viewModel.registerPassword = it },
                    error = state.fieldErrors[AuthField.PASSWORD],
                    focusRequester = requesters.getValue(AuthField.PASSWORD),
                    contentType = ContentType.NewPassword,
                    onDone = submit,
                    support = "At least 12 characters. No other rules.",
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = submit,
                    enabled = !state.inFlight && secondsLeft == 0L,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(56.dp),
                ) { Text("Create account") }
            }
            val failure = state.failure
            val notice = Modifier.padding(top = 20.dp)
            when {
                failure is AuthFailure.Rate -> {
                    RateLimitNotice(secondsLeft, notice)
                }

                // The invite refusal: the server's words, then what to check.
                failure is AuthFailure.Refused && failure.status == 401 && failure.fieldErrors.isEmpty() -> {
                    Notice(
                        Icons.Rounded.KeyOff,
                        isError = true,
                        modifier =
                            notice.semantics {
                                liveRegion =
                                    LiveRegionMode.Assertive
                            },
                    ) {
                        Column {
                            Text(
                                failure.detail,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(INVITE_HELP, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                else -> {
                    FailureNotice(failure, notice)
                }
            }
        }
    }
}
