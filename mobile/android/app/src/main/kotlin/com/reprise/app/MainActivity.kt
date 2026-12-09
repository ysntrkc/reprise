package com.reprise.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.reprise.app.reminder.ACTION_OPEN_TODAY
import com.reprise.app.session.rest.EXTRA_SESSION
import com.reprise.app.session.today.ACTION_EMPTY_SESSION
import com.reprise.app.ui.theme.RepriseTheme
import com.reprise.core.share.isShareToken
import com.reprise.core.share.tokenFromPaste

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as RepriseApplication).container
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent { RepriseTheme { RepriseRoot(container, version) } }
        (application as RepriseApplication).watchSession()
        // A recreation (rotation, theme) re-delivers the launch intent; it was already acted on.
        val launch = intent
        if (launch.action == Intent.ACTION_VIEW) setIntent(Intent(launch).setData(null))
        if (savedInstanceState == null) open(launch)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent) = (application as RepriseApplication).container.openFrom(intent)
}

/** Turn launcher, notification and App Link intents into in-memory requests to the root. */
internal fun AppContainer.openFrom(intent: Intent) {
    if (intent.action == Intent.ACTION_VIEW) {
        val uri = intent.data ?: return
        if (!uri.scheme.equals("https", ignoreCase = true)) return
        val token = tokenFromPaste(uri.toString())
        if (isShareToken(token)) shareToOpen.value = token
        return
    }
    intent.getStringExtra(EXTRA_SESSION)?.let { sessionToOpen.value = it }
    if (intent.action == ACTION_OPEN_TODAY) openToday.value = true
    if (intent.action == ACTION_EMPTY_SESSION) startEmpty.value = true
}
