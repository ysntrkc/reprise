package com.reprise.app.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.reprise.app.MainActivity
import com.reprise.app.R

private const val REMINDERS_CHANNEL = "reminders"
private const val REMINDER_NOTIFICATION_ID = 3
internal const val ACTION_OPEN_TODAY = "com.reprise.app.OPEN_TODAY"

internal fun ensureReminderChannel(manager: NotificationManager) {
    manager.createNotificationChannel(
        NotificationChannel(REMINDERS_CHANNEL, "Reminders", NotificationManager.IMPORTANCE_DEFAULT),
    )
}

internal fun postReminderNotification(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    val manager = context.getSystemService(NotificationManager::class.java)
    ensureReminderChannel(manager)
    val tap =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_TODAY)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
    manager.notify(
        REMINDER_NOTIFICATION_ID,
        Notification
            .Builder(context, REMINDERS_CHANNEL)
            .setSmallIcon(R.drawable.ic_brand)
            .setContentTitle("Time to train")
            .setContentText("Open Reprise to start your next session")
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build(),
    )
}

internal fun cancelReminderNotification(context: Context) {
    context.getSystemService(NotificationManager::class.java).cancel(REMINDER_NOTIFICATION_ID)
}
