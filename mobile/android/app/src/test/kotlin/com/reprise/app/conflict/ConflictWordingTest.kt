package com.reprise.app.conflict

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of `wordingFor` in `web/src/components/ConflictBanner.tsx`, with frame 07's "session". */
class ConflictWordingTest {
    private fun labels(wording: Wording) = wording.choices.map { it.label to it.keepMine }

    @Test
    fun should_offerBothCopies_when_aRowChangedInTwoPlaces() {
        // Given / When
        val wording = wordingFor("VERSION_MISMATCH", "UPSERT", nounFor("WORKOUT_SESSION"))

        // Then
        assertEquals("This session changed in two places.", wording.headline)
        assertTrue(wording.showLocal && wording.showServer)
        assertEquals(listOf("Keep mine" to true, "Keep theirs" to false), labels(wording))
    }

    @Test
    fun should_offerANewCopyOrTheDeletion_when_deletedElsewhereWhileEditing() {
        // Given / When
        val wording = wordingFor("DELETED", "UPSERT", nounFor("WORKOUT_SESSION"))

        // Then: the tombstone is not a copy anyone can choose
        assertEquals("This session was deleted somewhere else while you were editing it.", wording.headline)
        assertTrue(wording.showLocal)
        assertFalse(wording.showServer)
        assertEquals(listOf("Keep mine as a new session" to true, "Accept the deletion" to false), labels(wording))
    }

    @Test
    fun should_offerDeletingOrKeeping_when_youDeletedARowThatChanged() {
        // Given / When
        val wording = wordingFor("VERSION_MISMATCH", "DELETE", nounFor("ROUTINE"))

        // Then: a delete has no copy of its own to show
        assertEquals("You deleted this routine, and it changed on the server since.", wording.headline)
        assertFalse(wording.showLocal)
        assertTrue(wording.showServer)
        assertEquals(listOf("Delete it anyway" to true, "Keep the server's copy" to false), labels(wording))
    }

    @Test
    fun should_offerOneButton_when_bothSidesDeletedIt() {
        // Given / When
        val wording = wordingFor("DELETED", "DELETE", nounFor("PLACE"))

        // Then: every answer ends with the row gone, so a second button would be a false choice
        assertEquals("You deleted this place, and it was already deleted somewhere else.", wording.headline)
        assertFalse(wording.showLocal || wording.showServer)
        assertEquals(listOf("Accept the deletion" to false), labels(wording))
    }

    @Test
    fun should_explainTheWindowWithNoPlainKeepMine_when_theReopenWasRefused() {
        // Given / When
        val wording = wordingFor("REOPEN_WINDOW_CLOSED", "UPSERT", nounFor("WORKOUT_SESSION"))

        // Then
        assertEquals(
            "This session was completed more than 48 hours before it was reopened, so the server kept it completed.",
            wording.headline,
        )
        assertEquals(
            listOf("Keep my changes, left completed" to true, "Keep the server copy" to false),
            labels(wording),
        )
    }

    @Test
    fun should_nameEveryMirroredType_when_wording() {
        // Given / When / Then
        assertEquals(
            listOf("routine", "session", "place", "symptom", "symptom issue"),
            listOf("ROUTINE", "WORKOUT_SESSION", "PLACE", "SYMPTOM_ENTRY", "SYMPTOM_ISSUE").map(::nounFor),
        )
    }

    @Test
    fun should_summariseEachTypeInItsOwnTerms_when_describingACopy() {
        // Given / When / Then
        assertEquals(
            "Push day, Tuesday 10 November",
            summaryOf("WORKOUT_SESSION", json("""{"performedOn":"2026-11-10"}"""), "Push day"),
        )
        assertEquals(
            "Tuesday 10 November",
            summaryOf("WORKOUT_SESSION", json("""{"performedOn":"2026-11-10"}"""), null),
        )
        assertEquals("Legs", summaryOf("ROUTINE", json("""{"name":"Legs"}"""), null))
        assertEquals(
            "11 Nov 2026 · Left knee · 6/10 · Sharp on stairs",
            summaryOf(
                "SYMPTOM_ENTRY",
                json(
                    """{"occurredOn":"2026-11-11","bodyRegion":"KNEE_LEFT","severity":6,""" +
                        """"description":"Sharp on stairs\nworse later"}""",
                ),
                null,
            ),
        )
        assertEquals("Symptom details unavailable", summaryOf("SYMPTOM_ENTRY", json("{}"), null))
        assertEquals(
            "Tennis elbow · Right elbow · Open",
            summaryOf(
                "SYMPTOM_ISSUE",
                json("""{"title":"Tennis elbow","bodyRegion":"ELBOW_RIGHT","resolvedOn":null}"""),
                null,
            ),
        )
        assertEquals(
            "Issue details unavailable · Resolved",
            summaryOf("SYMPTOM_ISSUE", json("""{"resolvedOn":"2026-11-01"}"""), null),
        )
    }

    @Test
    fun should_countExercisesAndSets_when_aSessionHasThem() {
        // Given / When / Then
        assertEquals(
            "2 · 5",
            exercisesAndSets(json("""{"exercises":[{"sets":[{},{},{}]},{"sets":[{},{}]}]}""")),
        )
        assertEquals(null, exercisesAndSets(json("""{"name":"no exercises"}""")))
    }

    private fun json(text: String) = Json.parseToJsonElement(text)
}
