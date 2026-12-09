package com.reprise.app.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.reprise.core.api.model.GrantResponse
import com.reprise.core.tools.scopeLabel

internal enum class AssistantGuide(
    val label: String,
) {
    CHATGPT("ChatGPT"),
    CLAUDE("Claude"),
    CLAUDE_CODE("Claude Code"),
    COMPUTER("On your computer"),
}

@Composable
internal fun AssistantsScreen(
    model: AccountToolsViewModel<GrantResponse, Unit>,
    url: String,
    onBack: () -> Unit,
    onTokens: () -> Unit,
    initialGuide: AssistantGuide = AssistantGuide.CLAUDE,
) {
    ToolScreen("AI assistants", model, "The list of assistants needs a connection.", onBack) {
        ToolHeading("Connected assistants")
        ToolListStatus(model, "Loading assistants…", "No assistants connected yet.")
        val enabled = model.connected && !model.busy
        model.items.orEmpty().forEach { item ->
            key(item.id) { AssistantCard(item, enabled) { id -> model.revoke(id, item) } }
        }
        ConnectGuide(url, model.connected, initialGuide, onTokens)
    }
}

@Composable
private fun AssistantCard(
    item: GrantResponse,
    enabled: Boolean,
    onRevoke: (String) -> Unit,
) {
    ToolCard {
        val name = item.clientName ?: "Assistant"
        Text(name, style = MaterialTheme.typography.titleMedium)
        item.clientHost?.let { ToolCaption(it) }
        ScopeTags(item.scopes.orEmpty().map(::scopeLabel))
        val lastUsed = item.lastUsedAt?.let { "Last used ${toolDate(it)}" } ?: "Never used"
        ToolCaption("Connected ${toolDate(item.createdAt)} · $lastUsed")
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            RevokeButton(
                name,
                "Revoke this assistant?",
                enabled && item.id != null,
                "$name loses access to your Reprise data at once. To use it again, connect it again.",
            ) {
                item.id?.let(onRevoke)
            }
        }
    }
}

@Composable
private fun ConnectGuide(
    url: String,
    enabled: Boolean,
    initialGuide: AssistantGuide,
    onTokens: () -> Unit,
) {
    val context = LocalContext.current
    var guide by remember(initialGuide) { mutableStateOf(initialGuide) }
    var copied by remember(url) { mutableStateOf(false) }
    ToolHeading("Connect an assistant")
    ToolCard {
        ToolCaption("Reprise connector URL")
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolCode(url, Modifier.weight(1f))
            ToolCopyButton(if (copied) "Copied" else "Copy", enabled) {
                copyToolText(context, "Reprise connector URL", url)
                copied = true
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistantGuide.entries.forEach { option ->
            FilterChip(
                selected = guide == option,
                onClick = { guide = option },
                label = { Text(option.label) },
                modifier = ToolTarget,
                enabled = enabled,
            )
        }
    }
    GuideSteps(guide, url, enabled, onTokens)
    ToolCaption("Writing (logging sessions or measurements) works only when the Reprise server's write switch is on.")
}

@Composable
private fun GuideSteps(
    guide: AssistantGuide,
    url: String,
    enabled: Boolean,
    onTokens: () -> Unit,
) {
    val steps =
        when (guide) {
            AssistantGuide.CLAUDE -> {
                listOf(
                    "On claude.ai, open Settings → Connectors and choose \"Add custom connector\".",
                    "Enter \"Reprise\" and the URL above, leave the OAuth client fields empty, and add it.",
                    "Choose Connect, then sign in to Reprise and approve.",
                    "The connector also appears in Claude Desktop and the Claude mobile app; there is nothing to set up there.",
                )
            }

            AssistantGuide.CHATGPT -> {
                listOf(
                    "In ChatGPT on the web, open Settings → Apps & Connectors → Advanced and turn on Developer mode. It needs a paid plan.",
                    "Create a connector named \"Reprise\" with the URL above, and authentication OAuth.",
                    "Choose Connect. A Reprise page opens: sign in if asked, choose what ChatGPT may do, and approve.",
                    "In a chat, enable the Reprise connector from the tools menu.",
                )
            }

            AssistantGuide.CLAUDE_CODE -> {
                listOf(
                    "Run claude mcp add --transport http reprise $url",
                    "In Claude Code, run /mcp, choose reprise, and sign in to Reprise in the browser that opens.",
                    "Or, without signing in: create an API token in Settings and add --header \"Authorization: Bearer <token>\" to the command.",
                )
            }

            AssistantGuide.COMPUTER -> {
                emptyList()
            }
        }
    steps.forEachIndexed { index, step -> Text("${index + 1}. $step", style = MaterialTheme.typography.bodyMedium) }
    when (guide) {
        AssistantGuide.CLAUDE_CODE -> {
            TextButton(onTokens, modifier = ToolTarget, enabled = enabled) { Text("Create an API token in Settings") }
        }

        AssistantGuide.COMPUTER -> {
            val uri = LocalUriHandler.current
            Text(
                "Run the MCP server from a checkout over stdio with a personal API token. " +
                    "See the local setup guide for the claude_desktop_config.json snippet.",
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(
                onClick = {
                    uri.openUri(
                        "https://github.com/ysntrkc/reprise/blob/main/docs/reprise-mcp-server.md#local-setup--stdio",
                    )
                },
                modifier = ToolTarget,
                enabled = enabled,
            ) {
                Text("Local setup guide")
            }
        }

        AssistantGuide.CLAUDE, AssistantGuide.CHATGPT -> {
            return
        }
    }
}
