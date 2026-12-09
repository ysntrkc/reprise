package com.reprise.app.session.today

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.reprise.app.MainActivity
import com.reprise.app.R
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.rest.EXTRA_SESSION
import com.reprise.app.session.rest.openSession
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The launcher's Empty session: Train with the empty session's sheet, where the guard still asks. */
const val ACTION_EMPTY_SESSION = "com.reprise.app.EMPTY_SESSION"

/**
 * Frame 25's long-press shortcuts: "Resume Push A" while a session is open, "Empty session" always.
 * They follow the mirror, so a start, a completion, a delete or a pull all move them.
 */
class AppShortcuts(
    private val context: Context,
    private val reads: MirrorReads,
) {
    suspend fun watch() =
        combine(reads.sessions(), reads.routines(includeArchived = true)) { history, routines ->
            openSession(history.entries)?.let { open ->
                val name = routines.firstOrNull { it.id == open.draft.routineId }?.text("name") ?: "session"
                open.id to "Resume $name"
            }
        }.distinctUntilChanged().collect { resume ->
            ShortcutManagerCompat.setDynamicShortcuts(
                context,
                listOfNotNull(
                    resume?.let { (id, label) ->
                        shortcut("resume", label, R.drawable.ic_shortcut_resume, 0) { putExtra(EXTRA_SESSION, id) }
                    },
                    shortcut("empty", "Empty session", R.drawable.ic_shortcut_add, 1) { action = ACTION_EMPTY_SESSION },
                ),
            )
        }

    private fun shortcut(
        id: String,
        label: String,
        icon: Int,
        rank: Int,
        intent: Intent.() -> Unit,
    ) = ShortcutInfoCompat
        .Builder(context, id)
        .setShortLabel(label)
        .setIcon(IconCompat.createWithResource(context, icon))
        .setRank(rank)
        .setIntent(
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .apply(intent),
        ).build()
}
