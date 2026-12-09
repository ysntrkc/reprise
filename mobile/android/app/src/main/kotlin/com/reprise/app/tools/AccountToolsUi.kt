package com.reprise.app.tools

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.reprise.core.formatIsoDay
import java.time.Instant
import java.time.ZoneId

internal val ToolTarget = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)

@Composable
internal fun ToolScreen(
    title: String,
    model: AccountToolsViewModel<*, *>,
    offlineMessage: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val back = {
        model.leave()
        onBack()
    }
    BackHandler(onBack = back)
    val scroll = rememberScrollState()
    val issued = model.created != null
    val error = model.error
    LaunchedEffect(issued, error) {
        if (issued || error != null) scroll.scrollTo(0)
    }
    DataToolScreen(title, back, scroll = scroll) {
        if (!model.connected) ToolCaption(offlineMessage)
        error?.let { ToolNotice(it) }
        content()
    }
}

@Composable
internal fun ToolHeading(
    title: String,
    count: Int? = null,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        if (count != null) ToolCaption(count.toString())
    }
}

@Composable
internal fun ToolCaption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ToolNotice(text: String) {
    Text(
        text,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
internal fun ToolCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
internal fun ToolListStatus(
    model: AccountToolsViewModel<*, *>,
    loading: String,
    empty: String,
) {
    when {
        model.items?.isEmpty() == true -> ToolCaption(empty)
        model.items == null && model.connected && model.error == null -> ToolCaption(loading)
    }
}

@Composable
internal fun ScopeTags(
    scopes: List<String>,
    highlightSymptoms: Boolean = false,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        scopes.forEach { scope ->
            val color =
                if (highlightSymptoms && scope.startsWith("symptoms:")) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            Surface(shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, color), contentColor = color) {
                Text(
                    scope,
                    Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
internal fun RevokeButton(
    name: String,
    title: String,
    enabled: Boolean,
    detail: String? = null,
    onRevoke: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    TextButton(
        onClick = { confirming = true },
        modifier = ToolTarget.semantics { contentDescription = "Revoke $name" },
        enabled = enabled,
    ) {
        Text(
            "Revoke",
            color = if (enabled) MaterialTheme.colorScheme.error else Color.Unspecified,
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(title) },
            text = detail?.let { { Text(it) } },
            dismissButton = {
                TextButton(
                    onClick = { confirming = false },
                    modifier = ToolTarget.semantics { contentDescription = "Keep $name" },
                ) {
                    Text("Keep")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onRevoke()
                    },
                    modifier = ToolTarget.semantics { contentDescription = "Confirm revoke $name" },
                    enabled = enabled,
                ) {
                    Text("Revoke")
                }
            },
        )
    }
}

@Composable
internal fun ToolCode(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    textAlign: TextAlign = TextAlign.Start,
) {
    Surface(modifier, shape = MaterialTheme.shapes.small) {
        Text(text, Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, textAlign = textAlign, style = style)
    }
}

@Composable
internal fun ToolCopyButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick, modifier = ToolTarget, enabled = enabled) {
        Icon(Icons.Rounded.ContentCopy, contentDescription = null, Modifier.padding(end = 6.dp))
        Text(label)
    }
}

@Composable
internal fun ToolShareButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick, modifier = ToolTarget, enabled = enabled) {
        Icon(Icons.Rounded.Share, contentDescription = null, Modifier.padding(end = 6.dp))
        Text(label)
    }
}

internal fun copyToolText(
    context: Context,
    label: String,
    value: String,
    sensitive: Boolean = false,
) {
    val clip = ClipData.newPlainText(label, value)
    if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

internal fun shareToolText(
    context: Context,
    value: String,
) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, value)
        }
    context.startActivity(Intent.createChooser(send, null))
}

internal fun toolDate(value: String?): String =
    value?.let {
        runCatching {
            Instant
                .parse(it)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
                .toString()
        }.getOrNull()
            ?.let(::formatIsoDay)
    } ?: "—"
