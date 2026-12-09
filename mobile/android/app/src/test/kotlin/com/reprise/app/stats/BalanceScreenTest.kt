package com.reprise.app.stats

import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.reprise.app.AppContainer
import com.reprise.app.RepriseRoot
import com.reprise.app.auth.awaitText
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.sync.SYNC_META_KEY
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class BalanceScreenTest {
    @get:Rule val compose = createComposeRule()

    private val db = inMemoryDb()
    private val context = RuntimeEnvironment.getApplication()
    private val tokens = MemoryTokenStore(StoredTokens("a", "r"))
    private val pulledAt =
        LocalDateTime
            .of(2026, 11, 22, 9, 14)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toString()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
    }

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
        db.close()
    }

    @Test
    fun should_showRankedMusclesAndSyncTime_when_theMirrorHasCompletedSessions() {
        // Given: three muscles, including a tie, and one set without a catalogue entry.
        runBlocking {
            db.meta().put(MetaEntity(SYNC_META_KEY, lastPulledAt = pulledAt))
            db.mirror().upsert(
                listOf(
                    exercise("press", """{"primaryMuscles":["chest"],"secondaryMuscles":["triceps","shoulders"]}"""),
                    session("recent", "2026-11-21"),
                ),
            )
        }
        val app = recreateApp()
        compose.setContent { RepriseRoot(app, "0.1.0") }

        // When
        openBalance()

        // Then: each bar is one accessibility stop containing its displayed muscle and value.
        compose.awaitText("From this phone's data, last synced 22 Nov 2026, 09:14")
        compose.onNodeWithText("Sets per week").assertExists()
        compose.onNodeWithText("Not trained").assertExists()
        compose.onNodeWithText("14 of 17").assertExists()
        compose.onNodeWithText("Middle back").assertExists()
        compose.onNodeWithText("1.0 sets per week not attributed to a muscle").assertExists()
        val rows =
            listOf("Chest" to "1.0", "Shoulders" to "0.5", "Triceps" to "0.5").map { (muscle, value) ->
                compose
                    .onNode(hasText(muscle) and hasText(value))
                    .fetchSemanticsNode()
                    .boundsInRoot.top
            }
        assertEquals(rows.sorted().distinct(), rows)
        tab("Stats").assertIsSelected()
        compose.onNodeWithContentDescription("Back to Stats").performClick()
        compose.awaitText("Stats need a connection.")
    }

    @Test
    fun should_restoreTheSelectedWindow_when_theAppIsRecreated() {
        // Given: the completed session is visible only in the four-week window.
        runBlocking {
            db.mirror().upsert(
                listOf(exercise("press", """{"primaryMuscles":["chest"]}"""), session("older", "2026-11-08")),
            )
        }
        val app = mutableStateOf(recreateApp())
        compose.setContent { key(app.value) { RepriseRoot(app.value, "0.1.0") } }
        openBalance()
        compose.awaitText("No completed sessions in this window")
        compose.onNodeWithText("7 days").assertIsSelected().assertHeightIsAtLeast(48.dp)

        // When
        compose
            .onNodeWithText("28 days")
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.awaitText("Four-week average, sets per week")
        compose.onNode(hasText("Chest") and hasText("0.3")).assertExists()
        compose.onNodeWithText("28 days").assertIsSelected()
        compose.onNodeWithText("7 days").assertIsNotSelected()

        // Then: a new container and repository pick up the Room preference.
        val recreated = recreateApp()
        compose.runOnIdle { app.value = recreated }
        openBalance()
        compose.awaitText("Four-week average, sets per week")
        compose.onNodeWithText("28 days").assertIsSelected()
        compose.onNode(hasText("Chest") and hasText("0.3")).assertExists()
    }

    @Test
    fun should_showTheFourWeekEmptyStateAndNeverSyncedCopy_when_theMirrorIsEmpty() {
        // Given
        val app = recreateApp()
        compose.setContent { RepriseRoot(app, "0.1.0") }
        openBalance()
        compose.awaitText("Sets per week")

        // When
        compose.onNodeWithText("28 days").performClick()

        // Then
        compose.awaitText("Four-week average, sets per week")
        compose.onNodeWithText("No completed sessions in this window").assertExists()
        compose.onNodeWithText("From this phone's data, not yet synced").assertExists()
        compose.onNodeWithText("Not trained").assertDoesNotExist()
    }

    @Test
    fun should_drawBarsWithoutMakingRequests_when_offline() {
        // Given
        MockWebServer().use { server ->
            runBlocking {
                db.mirror().upsert(
                    listOf(exercise("press", """{"primaryMuscles":["chest"]}"""), session("recent", "2026-11-21")),
                )
            }
            val app = recreateApp(server.url("/api/v1").toString())
            compose.setContent { RepriseRoot(app, "0.1.0") }

            // When
            openBalance()
            compose.awaitText("Sets per week")
            compose.onNodeWithText("28 days").performClick()

            // Then: the selection and new bars are rendered before checking for requests.
            compose.awaitText("Four-week average, sets per week")
            compose.onNode(hasText("Chest") and hasText("0.3")).assertExists()
            compose.runOnIdle { assertEquals(0, server.requestCount) }
        }
    }

    private fun recreateApp(baseUrl: String = "https://example.invalid/api/v1") =
        AppContainer(
            context = context,
            db = db,
            tokens = tokens,
            baseUrl = baseUrl,
            cacheDir = context.cacheDir,
            workManager = WorkManager.getInstance(context),
            online = MutableStateFlow(false),
            clock = { Instant.parse(pulledAt) },
        )

    private fun openBalance() {
        compose.awaitText("Empty session")
        tab("Stats").performClick()
        compose.awaitText("Stats need a connection.")
        compose.onNodeWithText("Muscle balance").performClick()
    }

    private fun tab(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun exercise(
        id: String,
        json: String,
    ) = MirrorEntity("EXERCISE", id, pulledAt, null, json)

    private fun session(
        id: String,
        day: String,
    ) = MirrorEntity(
        "WORKOUT_SESSION",
        id,
        pulledAt,
        null,
        """
        {"status":"COMPLETED","performedOn":"$day","exercises":[
          {"exerciseId":"press","sets":[{"setType":"WORKING","completed":true}]},
          {"exerciseId":"missing","sets":[{"setType":"WORKING","completed":true}]}
        ]}
        """.trimIndent(),
    )
}
