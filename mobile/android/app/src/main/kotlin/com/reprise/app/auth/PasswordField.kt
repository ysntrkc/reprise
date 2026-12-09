package com.reprise.app.auth

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** An outlined field with the frames' error treatment: the message below, an error icon at the end. */
@Composable
fun AuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
    focusRequester: FocusRequester,
    contentType: ContentType?,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
    modifier: Modifier = Modifier,
    support: String? = null,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    onDone: () -> Unit = {},
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textStyle: TextStyle = LocalTextStyle.current,
    trailing: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        textStyle = LocalTextStyle.current.merge(textStyle),
        value = value,
        enabled = enabled,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = error != null,
        supportingText = (error ?: support)?.let { { Text(it) } },
        trailingIcon =
            if (error == null && trailing == null) {
                null
            } else {
                {
                    Row {
                        if (error !=
                            null
                        ) {
                            Icon(
                                Icons.Rounded.Error,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                        trailing?.invoke()
                    }
                }
            },
        singleLine = true,
        visualTransformation = visualTransformation,
        keyboardOptions =
            KeyboardOptions(
                capitalization = capitalization,
                autoCorrectEnabled = false,
                keyboardType = keyboardType,
                imeAction = imeAction,
            ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier =
            modifier
                .focusRequester(focusRequester)
                .semantics { if (contentType != null) this.contentType = contentType },
    )
}

/** One password field with a show/hide eye and no confirm field (phase 6 R-rules). */
@Composable
fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    focusRequester: FocusRequester,
    contentType: ContentType,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    support: String? = null,
    label: String = "Password",
    imeAction: ImeAction = ImeAction.Done,
    enabled: Boolean = true,
) {
    var shown by remember { mutableStateOf(false) }
    AuthTextField(
        value = value,
        enabled = enabled,
        onValueChange = onValueChange,
        label = label,
        error = error,
        focusRequester = focusRequester,
        contentType = contentType,
        keyboardType = KeyboardType.Password,
        imeAction = imeAction,
        modifier = modifier,
        support = support,
        onDone = onDone,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = {
            IconButton(
                onClick = { shown = !shown },
                enabled = enabled,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (shown) "Hide password" else "Show password",
                )
            }
        },
    )
}
