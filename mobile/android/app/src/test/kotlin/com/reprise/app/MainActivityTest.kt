package com.reprise.app

import android.content.Intent
import android.database.Cursor
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.reprise.app.auth.awaitText
import com.reprise.app.session.rest.EXTRA_SESSION
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric.buildActivity
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The real Application and Activity, as a fresh install starts them. */
@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun should_openSignIn_when_freshlyInstalled() {
        // Given / When: launched by the rule

        // Then
        compose.awaitText("Your training, on this phone, even without signal.")
    }

    @Test
    fun should_notOpenTheLaunchSessionAgain_when_theActivityIsRecreated() {
        // Given: opened from the notification (signed out, so the request stays where it was put)
        val app = ApplicationProvider.getApplicationContext<RepriseApplication>()
        val launch = Intent(app, MainActivity::class.java).putExtra(EXTRA_SESSION, "s1")
        compose.activityRule.scenario.close()
        ActivityScenario.launch<MainActivity>(launch).use { scenario ->
            assertEquals("s1", app.container.sessionToOpen.value)
            app.container.sessionToOpen.value = null

            // When: a rotation or a theme change
            scenario.recreate()

            // Then: the old launch is not replayed
            assertNull(app.container.sessionToOpen.value)
        }
    }

    @Test
    fun should_keepTheShareOutOfStorage_when_openedWhileSignedOut() {
        // Given
        val app = ApplicationProvider.getApplicationContext<RepriseApplication>()
        val token = "a".repeat(43)
        val launch = shareIntent(app, token)
        compose.activityRule.scenario.close()

        // When
        buildActivity(MainActivity::class.java, launch).setup().use { controller ->
            // Then: launch and warm intents queue only a valid credential in memory.
            assertNull(controller.get().intent.data)
            assertEquals(token, app.container.shareToOpen.value)
            val replacement = "b".repeat(43)
            controller.newIntent(shareIntent(app, replacement))
            assertNull(controller.get().intent.data)
            assertEquals(replacement, app.container.shareToOpen.value)
            controller.newIntent(shareIntent(app, "invalid"))
            assertEquals(replacement, app.container.shareToOpen.value)

            assertTokensAreNotStored(app, listOf(token, replacement))
        }
    }

    private fun assertTokensAreNotStored(
        app: RepriseApplication,
        tokens: List<String>,
    ) {
        val database = app.container.db.openHelper.readableDatabase
        database.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { tables ->
            while (tables.moveToNext()) {
                database.query("SELECT * FROM ${tables.getString(0)}").use { rows ->
                    while (rows.moveToNext()) {
                        val textColumns =
                            (0 until rows.columnCount).filter {
                                rows.getType(it) ==
                                    Cursor.FIELD_TYPE_STRING
                            }
                        assertFalse(textColumns.any { column -> tokens.any { it in rows.getString(column) } })
                    }
                }
            }
        }
        val directories = listOf(File(app.filesDir, "datastore"), File(app.applicationInfo.dataDir, "shared_prefs"))
        for (directory in directories) {
            for (file in directory.walkTopDown().filter(File::isFile)) {
                val contents = file.readBytes().decodeToString()
                assertFalse(tokens.any { it in contents })
            }
        }
    }

    private fun shareIntent(
        app: RepriseApplication,
        token: String,
    ) = Intent(Intent.ACTION_VIEW, Uri.parse("https://app.reprise.fyi/share/$token"), app, MainActivity::class.java)
}
