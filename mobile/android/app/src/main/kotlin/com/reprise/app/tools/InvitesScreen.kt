package com.reprise.app.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.reprise.core.api.model.CreateInviteRequest
import com.reprise.core.api.model.InviteResponse
import com.reprise.core.api.model.InviteSummaryResponse
import com.reprise.core.tools.InviteStatus
import com.reprise.core.tools.inviteLink
import com.reprise.core.tools.inviteStatus

@Composable
internal fun AdminInvites(
    admin: Boolean,
    onRefused: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (admin) {
        content()
    } else {
        LaunchedEffect(Unit) { onRefused() }
    }
}

@Composable
internal fun InvitesScreen(
    model: AccountToolsViewModel<InviteSummaryResponse, InviteResponse>,
    create: suspend (CreateInviteRequest) -> InviteResponse,
    origin: String,
    now: () -> String,
    onBack: () -> Unit,
) {
    ToolScreen("Invites", model, "The invite list needs a connection.", onBack) {
        ToolCaption("Reprise is invite-only. One code lets one person create an account.")
        val enabled = model.connected && !model.busy
        val issued = model.created
        val code = issued?.code
        if (issued == null || code == null) {
            InviteForm(enabled) { draft ->
                model.create {
                    create(draft).also {
                        check(!it.code.isNullOrEmpty()) { "The server did not return the invite code." }
                    }
                }
            }
        } else {
            IssuedInvite(issued, code, origin, model.connected, model::dismissCreated)
        }
        ToolHeading("Your invites", model.items?.size)
        ToolListStatus(model, "Loading invites…", "No invites yet. Create one above to let someone in.")
        val time = now()
        model.items.orEmpty().sortedByDescending { it.createdAt }.forEach { item ->
            key(item.id) { InviteCard(item, time, enabled) { id -> model.revoke(id, item) } }
        }
        ToolCaption("Codes are never shown again. Lost one? Revoke it and create another.")
    }
}

@Composable
private fun InviteForm(
    enabled: Boolean,
    onCreate: (CreateInviteRequest) -> Unit,
) {
    var email by remember { mutableStateOf("") }
    var days by remember { mutableStateOf(7) }
    ToolHeading("Invite someone")
    OutlinedTextField(
        value = email,
        onValueChange = { email = it.take(255) },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text("Email (optional)") },
        placeholder = { Text("name@example.com") },
        supportingText = {
            ToolCaption(
                "Only this address can use the code. Leave it empty for whoever you give it to.",
            )
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        singleLine = true,
    )
    ToolCaption("Expires in")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1, 7, 30).forEach { option ->
            FilterChip(
                selected = days == option,
                onClick = { days = option },
                label = { Text(if (option == 1) "1 day" else "$option days") },
                modifier = ToolTarget,
                enabled = enabled,
            )
        }
    }
    Button(
        onClick = { onCreate(CreateInviteRequest(email.trim().ifEmpty { null }, days)) },
        modifier = Modifier.fillMaxWidth().then(ToolTarget),
        enabled = enabled,
    ) {
        Text("Create invite")
    }
}

@Composable
private fun IssuedInvite(
    invite: InviteResponse,
    code: String,
    origin: String,
    enabled: Boolean,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    ToolCard {
        ToolHeading("Invite code")
        ToolCode(
            code,
            Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        val recipient = invite.email?.let { "For $it" } ?: "For anyone with the code"
        ToolCaption("$recipient · expires ${toolDate(invite.expiresAt)}")
        ToolCaption("Shown only now. Copy or share it before you leave this page.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolCopyButton("Copy code", enabled) {
                copyToolText(context, "Invite code", code, sensitive = true)
                copied = true
            }
            ToolShareButton("Share link", enabled) { shareToolText(context, inviteLink(origin, code)) }
        }
        if (copied) ToolCaption("Copied.")
        TextButton(onDone, modifier = ToolTarget, enabled = enabled) { Text("Invite someone else") }
    }
}

@Composable
private fun InviteCard(
    item: InviteSummaryResponse,
    now: String,
    enabled: Boolean,
    onRevoke: (String) -> Unit,
) {
    val status = inviteStatus(item.expiresAt, item.acceptedAt, now)
    val statusLabel =
        when (status) {
            InviteStatus.PENDING -> "Pending"
            InviteStatus.ACCEPTED -> "Accepted"
            InviteStatus.EXPIRED -> "Expired"
        }
    val date =
        when (status) {
            InviteStatus.PENDING -> "Expires ${toolDate(item.expiresAt)}"
            InviteStatus.ACCEPTED -> toolDate(item.acceptedAt)
            InviteStatus.EXPIRED -> toolDate(item.expiresAt)
        }
    val name = item.email ?: "Anyone with the code"
    ToolCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ScopeTags(listOf(statusLabel))
                    ToolCaption(date)
                }
            }
            if (status != InviteStatus.ACCEPTED) {
                val label = item.email ?: "$name, expires ${toolDate(item.expiresAt)}"
                RevokeButton(
                    label,
                    "Revoke this invite?",
                    enabled && item.id != null,
                    "The code stops working at once.",
                ) {
                    item.id?.let(onRevoke)
                }
            }
        }
    }
}
