package com.reprise.app.journey

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class SharedLinkJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_openAWeightlessCopy_when_theRecipientAddsAnAppLink() {
        val name = "Shared routine ${UUID.randomUUID().toString().take(8)}"
        val exercise = "Journey barbell row"
        rig.launch().use { scenario ->
            // Given: the sharer owns a weighted routine and the recipient is signed in on the phone
            rig.ensureRecipient()
            val sourceId = rig.createRoutine(name, listOf(strength(exercise, 0, 2, 8, 60.0)))
            assertEquals(
                60.0,
                rig
                    .routine(sourceId)
                    .exercises
                    .single()["targetWeightKg"]!!
                    .jsonPrimitive.double,
                0.0,
            )
            rig.signIn(compose, asRecipient = true)

            // When: the phone receives the link and the recipient accepts the preview
            rig.openShareLink(scenario, sourceId)
            compose.awaitText(name).assertIsDisplayed()
            compose.awaitText(exercise).assertIsDisplayed()
            compose.awaitText("Add to my routines").performClick()

            // Then: the recipient's copy opens in the editor with both weight fields empty
            val editorName = hasSetTextAction() and hasText(name)
            compose.waitUntilAtLeastOneExists(editorName, JOURNEY_TIMEOUT)
            compose.onNode(editorName).assertIsDisplayed()
            compose.onNodeWithContentDescription("Open $exercise").performScrollTo().performClick()
            for (set in 1..2) {
                compose
                    .onNodeWithContentDescription("Set $set starting weight")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
            }

            // Then: the recipient owns a distinct routine whose stored weights are also absent
            val copy = checkNotNull(rig.localRoutine(name)) { "Accepted routine did not reach the recipient's mirror" }
            assertNotEquals(sourceId, copy.id)
            val server = rig.routine(copy.id, asRecipient = true)
            assertEquals(name, server.name)
            val entry = server.exercises.single()
            assertEquals(exercise, entry["customName"]!!.jsonPrimitive.content)
            assertNull("Scalar starting weight", entry["targetWeightKg"]?.takeUnless { it is JsonNull })
            assertNull("Per-set starting weights", entry["targetSetWeightsKg"]?.takeUnless { it is JsonNull })
        }
    }
}
