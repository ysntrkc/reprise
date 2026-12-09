package com.reprise.app.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.reprise.app.auth.AuthField
import com.reprise.app.auth.AuthViewModel
import com.reprise.app.auth.FailureNotice
import com.reprise.app.auth.FocusFirstError
import com.reprise.app.auth.PasswordField
import com.reprise.app.auth.RateLimitNotice
import com.reprise.app.auth.rememberSecondsLeft

/** Frame 09. On success the caller shows the snackbar and goes back; this phone stays signed in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangePasswordScreen(
    viewModel: AuthViewModel,
    onChanged: () -> Unit,
    onBack: () -> Unit,
) {
    val state = viewModel.changeState
    val secondsLeft = rememberSecondsLeft(state.retryUntil, viewModel.now)
    val current = remember { FocusRequester() }
    val new = remember { FocusRequester() }
    FocusFirstError(state, mapOf(AuthField.CURRENT_PASSWORD to current, AuthField.NEW_PASSWORD to new))
    val submit = { viewModel.changePassword(onChanged) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Change password") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, top = 16.dp, end = 24.dp, bottom = 32.dp),
        ) {
            Text(
                "You need your current password. The new one needs at least 12 characters.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            PasswordField(
                value = viewModel.currentPassword,
                onValueChange = { viewModel.currentPassword = it },
                label = "Current password",
                error = state.fieldErrors[AuthField.CURRENT_PASSWORD],
                focusRequester = current,
                contentType = ContentType.Password,
                imeAction = ImeAction.Next,
                onDone = submit,
                modifier = Modifier.fillMaxWidth(),
            )
            PasswordField(
                value = viewModel.newPassword,
                onValueChange = { viewModel.newPassword = it },
                label = "New password",
                error = state.fieldErrors[AuthField.NEW_PASSWORD],
                focusRequester = new,
                contentType = ContentType.NewPassword,
                support = "At least 12 characters. No other rules.",
                onDone = submit,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = submit,
                enabled = !state.inFlight && secondsLeft == 0L,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(56.dp),
            ) { Text("Change password") }
            RateLimitNotice(secondsLeft)
            FailureNotice(state.failure)
        }
    }
}
