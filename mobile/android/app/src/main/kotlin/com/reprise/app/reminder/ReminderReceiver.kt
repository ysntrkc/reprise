package com.reprise.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.reprise.app.RepriseApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) = work(context) { it.onAlarm() }
}

class ReminderRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            -> work(context) { it.reschedule() }
        }
    }
}

private fun BroadcastReceiver.work(
    context: Context,
    job: suspend (ReminderScheduler) -> Unit,
) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
        try {
            val app = context.applicationContext as RepriseApplication
            job(app.container.reminderScheduler)
        } finally {
            pending.finish()
        }
    }
}
