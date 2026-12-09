package com.reprise.app.tools

import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.RelativeDateTimeUnit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.reprise.core.api.model.ApiTokenResponse
import com.reprise.core.api.model.CreateApiTokenRequest
import com.reprise.core.api.model.CreatedApiTokenResponse
import com.reprise.core.tools.TOKEN_SCOPE_ROWS
import com.reprise.core.tools.symptomScopeWarning
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun TokensScreen(
    model: AccountToolsViewModel<ApiTokenResponse, CreatedApiTokenResponse>,
    create: suspend (CreateApiTokenRequest) -> CreatedApiTokenResponse,
    onBack: () -> Unit,
    onAssistants: () -> Unit,
    now: () -> String,
) {
    ToolScreen("API tokens", model, "The token list needs a connection.", onBack) {
        ToolCaption(
            "Personal tokens let an assistant or script use your Reprise data. Each token only reaches what you tick.",
        )
        val enabled = model.connected && !model.busy
        val token = model.created?.token
        if (token == null) {
            TokenForm(enabled) { draft ->
                model.create {
                    create(draft).also {
                        check(!it.token.isNullOrEmpty()) { "The server did not return a token." }
                    }
                }
            }
        } else {
            NewToken(token, model.connected, model::dismissCreated) {
                model.leave()
                onAssistants()
            }
        }
        ToolHeading("Your tokens", model.items?.size)
        ToolListStatus(model, "Loading tokens…", "No tokens yet.")
        model.items.orEmpty().forEach { item ->
            key(item.id) { TokenCard(item, enabled, now) { id -> model.revoke(id, item) } }
        }
    }
}

@Composable
private fun TokenForm(
    enabled: Boolean,
    onCreate: (CreateApiTokenRequest) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var scopes by remember { mutableStateOf(emptySet<String>()) }
    var days by remember { mutableStateOf(90) }
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(80) },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text("Token name") },
        singleLine = true,
    )
    ToolHeading("Access")
    ScopeGrid(scopes, enabled) { scope ->
        scopes = if (scope in scopes) scopes - scope else scopes + scope
    }
    symptomScopeWarning(scopes.toList())?.let {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
            ToolNotice(it)
        }
    }
    ToolCaption("Write access also needs the server's assistant-write switch, which is off by default.")
    TokenExpiry(days, enabled) { days = it }
    Button(
        onClick = {
            val selected =
                CreateApiTokenRequest.Scopes.entries
                    .filter { it.value in scopes }
                    .toSet()
            onCreate(CreateApiTokenRequest(name.trim(), selected, days))
        },
        modifier = Modifier.fillMaxWidth().then(ToolTarget),
        enabled = enabled && name.isNotBlank() && scopes.isNotEmpty(),
    ) {
        Text("Create token")
    }
}

@Composable
private fun ScopeGrid(
    selected: Set<String>,
    enabled: Boolean,
    onToggle: (String) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Resource", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
            listOf("Read", "Write").forEach {
                Text(
                    it,
                    Modifier.width(64.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        TOKEN_SCOPE_ROWS.forEach { row ->
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(row.label, Modifier.weight(1f))
                ScopeCell(row.read, row.label, "Read", selected, enabled, onToggle)
                ScopeCell(row.write, row.label, row.writeName, selected, enabled, onToggle)
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun ScopeCell(
    scope: String?,
    resource: String,
    label: String,
    selected: Set<String>,
    enabled: Boolean,
    onToggle: (String) -> Unit,
) {
    if (scope == null) {
        Text("—", Modifier.width(64.dp), textAlign = TextAlign.Center)
        return
    }
    val checked = scope in selected
    Row(
        Modifier
            .width(64.dp)
            .sizeIn(minHeight = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle(scope) })
            .semantics { contentDescription = "$resource $label" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        if (label == "Log") ToolCaption(label)
    }
}

@Composable
private fun TokenExpiry(
    days: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ToolCaption("Expires after")
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = ToolTarget.semantics { contentDescription = "Expires after, $days days" },
            enabled = enabled,
        ) {
            Text("$days days")
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            listOf(30, 90, 365).forEach { option ->
                DropdownMenuItem(
                    text = { Text("$option days") },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                    modifier = ToolTarget,
                )
            }
        }
    }
}

@Composable
private fun NewToken(
    token: String,
    enabled: Boolean,
    onDone: () -> Unit,
    onAssistants: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    ToolCard {
        ToolHeading("New API token")
        ToolCode(token, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            ToolCaption("You will not see this token again.")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolCopyButton(if (copied) "Copied" else "Copy", enabled) {
                copyToolText(context, "API token", token, sensitive = true)
                copied = true
            }
            ToolShareButton("Share", enabled) { shareToolText(context, token) }
            Button(onDone, modifier = ToolTarget, enabled = enabled) { Text("Done") }
        }
        TextButton(onAssistants, modifier = ToolTarget, enabled = enabled) { Text("How to connect an assistant") }
    }
}

@Composable
private fun TokenCard(
    item: ApiTokenResponse,
    enabled: Boolean,
    now: () -> String,
    onRevoke: (String) -> Unit,
) {
    ToolCard {
        val name = item.name.orEmpty()
        val lastUsed = item.lastUsedAt?.let { lastUsed(it, now()) } ?: "Never"
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            ToolCaption("Last used: $lastUsed")
        }
        item.tokenPrefix?.let {
            Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
        ScopeTags(item.scopes.orEmpty().map { it.value }, highlightSymptoms = true)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { ToolCaption("Expires ${toolDate(item.expiresAt)}") }
            RevokeButton(name, "Revoke this token?", enabled && item.id != null) {
                item.id?.let(onRevoke)
            }
        }
    }
}

private fun lastUsed(
    at: String,
    now: String,
): String {
    val minutes =
        runCatching {
            Duration.between(Instant.parse(at), Instant.parse(now)).seconds.coerceAtLeast(0) / 60.0
        }.getOrNull()?.roundToInt() ?: return toolDate(at)
    val formatter = RelativeDateTimeFormatter.getInstance(Locale.ENGLISH)
    val hours = (minutes / 60.0).roundToInt()
    return when {
        minutes > 30 * 24 * 60 -> toolDate(at)
        minutes < 60 -> formatter.format(-minutes.toDouble(), RelativeDateTimeUnit.MINUTE)
        hours < 24 -> formatter.format(-hours.toDouble(), RelativeDateTimeUnit.HOUR)
        else -> formatter.format(-(hours / 24.0).roundToInt().toDouble(), RelativeDateTimeUnit.DAY)
    }
}
