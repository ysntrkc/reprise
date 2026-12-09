package com.reprise.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The seam the update dialog installs through. */
interface Installer {
    fun canInstall(): Boolean

    fun openInstallSettings()

    suspend fun install(apk: File)
}

/**
 * Hands a verified APK to Android's package installer, which asks the user to confirm; nothing
 * installs silently. Needs "install unknown apps" for this app, which only the user can grant.
 */
class ApkInstaller(
    private val context: Context,
) : Installer {
    override fun canInstall() = context.packageManager.canRequestPackageInstalls()

    override fun openInstallSettings() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override suspend fun install(apk: File) =
        withContext(Dispatchers.IO) {
            val installer = context.packageManager.packageInstaller
            val params =
                PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                try {
                    apk.inputStream().use { input ->
                        session.openWrite("base.apk", 0, apk.length()).use { output ->
                            input.copyTo(output)
                            session.fsync(output)
                        }
                    }
                } catch (failure: Exception) {
                    // A half-written session would hold its staged bytes until Android cleans it up.
                    session.abandon()
                    throw failure
                }
                // Mutable: the installer adds the status and the confirmation intent to it.
                val result =
                    PendingIntent.getBroadcast(
                        context,
                        id,
                        Intent(context, InstallResultReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                session.commit(result.intentSender)
            }
        }
}

/** Opens Android's confirmation screen when the installer asks for the user. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE) !=
            PackageInstaller.STATUS_PENDING_USER_ACTION
        ) {
            return
        }
        val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
