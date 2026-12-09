package com.reprise.app.routine

import com.reprise.app.auth.AuthRepository
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.db.PrefEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.routine.draftSignature
import com.reprise.core.session.LoggingKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoutineDraftStoreTest {
    private val db = inMemoryDb()
    private val store = RoutineDraftStore(db.prefs())
    private val draft =
        RoutineDraft(
            "Push",
            exercises =
                listOf(
                    RoutineEntry("entry", orderIndex = 0, bodyweight = false, targetSetWeightsKg = listOf(null, 10.0)),
                ),
        )

    @After
    fun tearDown() = db.close()

    @Test
    fun should_roundTripValuesAndVersion_when_storingAnExistingDraft() =
        runTest {
            // Given / When
            store.write("r1", draft, 7)
            // Then
            val stored = store.read("r1")!!
            assertEquals(7, stored.basedOnVersion)
            assertEquals(draftSignature(draft), draftSignature(stored.values))
            assertNotNull(db.prefs().observe("routineDraft.r1").first())
        }

    @Test
    fun should_preserveEveryEditorControl_when_roundTrippingAFullDraft() =
        runTest {
            // Given
            val values =
                draft.copy(
                    description = "Notes",
                    placeId = "",
                    archived = true,
                    exercises =
                        listOf(
                            RoutineEntry(
                                "entry",
                                exerciseId = "exercise",
                                customName = "Press",
                                orderIndex = 0,
                                kind = LoggingKind.STRENGTH,
                                bodyweight = false,
                                supersetGroup = "pair",
                                targetSets = 2.0,
                                targetReps = "8-10",
                                targetSetReps = listOf("8", "10"),
                                targetDurationSeconds = 30.0,
                                targetRestSeconds = 0.0,
                                targetWeightKg = 20.25,
                                targetSetWeightsKg = listOf(null, 10.0),
                                note = "",
                            ),
                        ),
                )
            // When
            store.write("r1", values, 7)
            // Then
            assertEquals(values, store.read("r1")!!.values)
        }

    @Test
    fun should_roundTripANullVersionAndClearOnlyItsKey_when_storingANewDraft() =
        runTest {
            // Given
            store.write("new", draft, null)
            store.write("r1", draft, 2)
            // When / Then
            assertNull(store.read("new")!!.basedOnVersion)
            store.clear("new")
            assertNull(store.read("new"))
            assertNotNull(store.read("r1"))
            store.clear("absent")
        }

    @Test
    fun should_readNone_when_theRowIsAbsentOrUnparseable() =
        runTest {
            // Given / When / Then
            assertNull(store.read("new"))
            for (raw in listOf(
                "not json",
                "[]",
                "{}",
                "{\"values\":{},\"basedOnVersion\":2}",
                "{\"values\":{\"name\":\"x\",\"exercises\":[]},\"basedOnVersion\":-1}",
                "{\"values\":{\"name\":4,\"exercises\":[]},\"basedOnVersion\":null}",
            )) {
                db.prefs().put(PrefEntity("routineDraft.new", raw))
                assertNull(raw, store.read("new"))
            }
        }

    @Test
    fun should_leaveNoRoutineDraft_when_signingOut() =
        runTest {
            // Given: local drafts also outlive an expired or missing credential
            store.write("new", draft, null)
            store.write("r1", draft, 2)
            val tokens = MemoryTokenStore()
            val auth =
                AuthRepository(db, ApiClient("http://localhost/api/v1", tokens), tokens, onSignedIn = {
                }, stopSync = {}, whileSyncIdle = { it() })
            // When
            auth.signOut()
            // Then
            assertNull(db.prefs().observe("routineDraft.new").first())
            assertNull(db.prefs().observe("routineDraft.r1").first())
        }

    @Test
    fun should_offerOnlyChangedDraftsOfTheSameKind_when_decidingWhetherToRestore() {
        // Given
        val changed = draft.copy(name = "Edited")
        val newDraft = StoredRoutineDraft(changed, null)
        val editDraft = StoredRoutineDraft(changed, 2)
        // When / Then: a stale edit is still restorable, with its original version
        assertTrue(restorable(newDraft, draft, isNew = true))
        assertTrue(restorable(editDraft, draft, isNew = false))
        assertFalse(restorable(newDraft, draft, isNew = false))
        assertFalse(restorable(editDraft, draft, isNew = true))
        assertFalse(restorable(null, draft, isNew = true))
        assertFalse(restorable(StoredRoutineDraft(draft.copy(description = "", archived = false), null), draft, true))
    }
}
