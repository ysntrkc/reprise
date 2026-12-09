package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class SymptomOfflineJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig(account = "symptom-offline")

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_syncANewIssueAndItsEntry_when_aSymptomIsRecordedFromFocusWithoutSignal() {
        val suffix = UUID.randomUUID().toString().take(8)
        val issueTitle = "Bench issue $suffix"
        val description = "Neck ache after bench $suffix"
        rig.withFixtures(compose, "/workout-sessions", "/routines") {
            // Given: the bench session is open when the gym loses its signal.
            val routine = rig.routine(rig.prepareBenchSession(compose))
            compose.awaitText(routine.name).performScrollTo().performClick()
            compose.awaitText("Start ${routine.name}").performClick()
            compose.awaitText("Log set 1")
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 0 }
            val session = checkNotNull(rig.sessionFrom(routine.id))
            rig.airplaneMode(true)
            compose.waitUntil(JOURNEY_TIMEOUT) { !rig.online() }

            // When: an entry with a new issue is recorded from the exercise's Focus details.
            compose.onNode(hasText(BENCH_PRESS) and hasClickAction()).performClick()
            compose.awaitText("Record a symptom for $BENCH_PRESS").performScrollTo().performClick()
            compose.awaitText("Record symptom")
            compose.onNodeWithContentDescription("Body region").performClick()
            compose.awaitText("Neck").performClick()
            enter("Description", description)
            val issue = hasContentDescription("Issue")
            compose.onNodeWithTag("symptom-fields").performScrollToNode(issue)
            compose.onNode(issue).performClick()
            compose.onNodeWithTag("diary-filter-options").performScrollToNode(hasText("New issue"))
            compose.awaitText("New issue").performClick()
            enter("New issue title", issueTitle)
            compose.awaitText("Save symptom").performClick()
            compose.waitUntilDoesNotExist(hasText("Record symptom"), JOURNEY_TIMEOUT)

            // Then: the diary shows the entry and its issue while both writes are still queued.
            // Saving replaces the detail sheet with Focus, whose exercise counter opens the session list.
            compose.awaitText("1 of 1").performClick()
            val backToTrain = hasContentDescription("Back to Train")
            compose.waitUntilAtLeastOneExists(backToTrain, JOURNEY_TIMEOUT)
            compose.onNode(backToTrain).performClick()
            compose.waitUntilAtLeastOneExists(hasText("Stats") and hasClickAction(), JOURNEY_TIMEOUT)
            rig.openTab(compose, "Stats")
            compose.awaitText("Symptom diary").performScrollTo().performClick()
            val entry = hasText(description) and hasText(issueTitle)
            compose.waitUntilAtLeastOneExists(hasScrollToIndexAction(), JOURNEY_TIMEOUT)
            val diary = compose.onNode(hasScrollToIndexAction())
            diary.performScrollToNode(entry)
            compose.onNode(entry).assertIsDisplayed()
            assertEquals(listOf("SYMPTOM_ISSUE", "SYMPTOM_ENTRY"), rig.pendingTypes())

            // When: the signal returns and WorkManager drains the outbox.
            rig.airplaneMode(false)
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.online() && rig.waiting() == 0 }

            // Then: the server has the entry with the original links. It only accepts an existing issue ID.
            val serverIssue = rig.symptomIssues().single { it["title"]?.jsonPrimitive?.content == issueTitle }
            val serverEntry = rig.symptoms().single { it["description"]?.jsonPrimitive?.content == description }
            assertEquals(serverIssue.id, serverEntry["issueId"]?.jsonPrimitive?.content)
            assertEquals(session.id, serverEntry["relatedSessionId"]?.jsonPrimitive?.content)
            assertEquals(
                session.exercises
                    .single()["exerciseId"]!!
                    .jsonPrimitive.content,
                serverEntry["relatedExerciseId"]?.jsonPrimitive?.content,
            )
            compose.onNode(hasText("Waiting for linked record")).assertDoesNotExist()
        }
    }

    private fun enter(
        label: String,
        value: String,
    ) {
        val field = hasSetTextAction() and hasText(label)
        compose.onNodeWithTag("symptom-fields").performScrollToNode(field)
        compose.onNode(field).performTextReplacement(value)
    }
}
