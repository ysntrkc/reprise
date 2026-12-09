package com.reprise.app.session.rest

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.reprise.app.RepriseApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private fun BroadcastReceiver.work(
    context: Context,
    job: suspend (SessionNotifier) -> Unit,
) {
    val notifier = (context.applicationContext as RepriseApplication).notifier
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
        try {
            job(notifier)
        } finally {
            pending.finish()
        }
    }
}

/** The ongoing notification's +30 s and Skip/Done. */
class RestActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action ?: return
        work(context) { it.act(action) }
    }
}

/** The exact alarm at a rest's end. */
class RestAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val sessionId = intent.getStringExtra(EXTRA_SESSION) ?: return
        work(context) { it.restOver(sessionId, SessionNotifier.textOf(intent), Foreground.shows(sessionId)) }
    }
}

/** What is on screen: only the open session buzzes itself, so only it suppresses its own alert. */
object Foreground {
    @Volatile
    private var started = 0

    /** The session whose screen is composed, set by `SessionScreen`. */
    @Volatile
    var session: String? = null

    val visible get() = started > 0

    fun shows(sessionId: String) = visible && session == sessionId

    fun started() {
        started++
    }

    fun stopped() {
        started = maxOf(0, started - 1)
    }
}
