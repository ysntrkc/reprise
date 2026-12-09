package com.reprise.app.exercise

import android.os.Looper
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.ProblemException
import com.reprise.app.data.api.defaultHttpClient
import com.reprise.app.data.db.stop
import com.reprise.app.place.PlacesRig
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.Problem
import com.reprise.core.exercise.ExerciseCriteria
import com.reprise.core.exercise.ExerciseDraft
import com.reprise.core.session.LoggingKind
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ExerciseViewModelsTest {
    private val rig = PlacesRig()
    private val models = mutableListOf<androidx.lifecycle.ViewModel>()

    @After
    fun tearDown() {
        models.forEach { it.stop() }
        rig.close()
    }

    private fun await(condition: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000
        while (!condition() && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue(condition())
    }

    @Test
    fun should_keepFacetsAndHideRecent_when_anyCriterionIsActive() {
        // Given
        rig.seedLibrary()
        val library = ExercisesViewModel(rig.reads).also { models += it }
        await {
            library.state.value
                ?.recent
                ?.size == 1
        }

        // When/Then: each criterion on its own hides Recent, including when nothing matches
        val options =
            listOf(
                ExerciseCriteria(q = "press") to listOf(BENCH, LANDMINE),
                ExerciseCriteria(equipment = "dumbbell") to listOf("curl"),
                ExerciseCriteria(muscle = "chest") to listOf(BENCH),
                ExerciseCriteria(category = "strength") to listOf(BENCH, LANDMINE),
                ExerciseCriteria(level = "intermediate") to listOf(LANDMINE),
                ExerciseCriteria(ownedOnly = true) to listOf(LANDMINE),
                ExerciseCriteria(q = "press", equipment = "barbell", muscle = "chest", ownedOnly = true) to emptyList(),
            )
        for ((criteria, ids) in options) {
            library.setCriteria(criteria)
            await { library.state.value?.criteria == criteria }
            val state = checkNotNull(library.state.value)
            assertFalse(state.idle)
            assertEquals(emptyList<String>(), state.recent.map { it.id })
            assertEquals(ids, state.exercises.map { it.id })
            assertEquals(listOf("barbell", "dumbbell"), state.facets.equipment)
        }
        library.setCriteria(ExerciseCriteria(q = "  "))
        await { library.state.value?.idle == true }
        assertEquals(
            listOf(BENCH),
            library.state.value
                ?.recent
                ?.map { it.id },
        )
    }

    @Test
    fun should_saveCleanListsAndKeepTheBaseVersion_when_theMirrorMovesMidEdit() {
        // Given
        rig.seedLibrary()
        val online = MutableStateFlow(true)
        val writes = mutableListOf<Triple<String, ExerciseDraft, Int>>()
        var saved = 0
        val editor =
            ExerciseEditorViewModel(
                LANDMINE,
                rig.reads,
                online,
                create = { _, _ -> error("must update") },
                update = { id, draft, version -> writes += Triple(id, draft, version) },
            ).also { models += it }
        await { editor.draft?.name == "Landmine press" }

        // When
        editor.change {
            copy(
                primaryMuscles = "  chest,, triceps, ",
                instructions = " Lower, then lift.\n\n Press up. ",
            )
        }
        rig.seed("EXERCISE", LANDMINE, """{"name":"Remote rename","ownerId":"me","version":3}""")
        editor.save { saved++ }

        // Then
        await { saved == 1 }
        val (id, draft, version) = writes.single()
        assertEquals(LANDMINE, id)
        assertEquals(2, version)
        assertEquals("Landmine press", draft.name)
        assertEquals(listOf("chest", "triceps"), draft.primaryMuscles)
        assertEquals(listOf("Lower, then lift.", "Press up."), draft.instructions)
    }

    @Test
    fun should_refuseOfflineAndKeepTheDraft_when_theServerRejectsSave() {
        // Given
        val online = MutableStateFlow(false)
        val writes = mutableListOf<ExerciseDraft>()
        val editor =
            ExerciseEditorViewModel(null, rig.reads, online, { _, draft ->
                writes += draft
                throw ProblemException(Problem(status = 409, title = "Conflict", detail = "That name is already used."))
            }, { _, _, _ -> error("must create") }).also { models += it }

        // When: try offline, then with only whitespace, then with a name
        editor.change { copy(name = "Sled") }
        editor.save { error("not saved") }
        assertTrue(writes.isEmpty())
        online.value = true
        await { editor.online }
        editor.change { copy(name = " ") }
        editor.save { error("not saved") }
        assertTrue(writes.isEmpty())
        editor.change { copy(name = "Sled", kind = LoggingKind.HOLD) }
        editor.save { error("not saved") }

        // Then
        await { editor.error == "That name is already used." }
        assertEquals(ExerciseDraft("Sled", LoggingKind.HOLD), writes.single())
        assertEquals("Sled", editor.draft?.name)
        assertTrue(editor.canSave)
    }

    @Test
    fun should_sendTheSameCreateId_when_retriedAfterALostResponse() {
        // Given
        val requests = mutableListOf<String>()
        val http =
            defaultHttpClient()
                .newBuilder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    requests += Buffer().apply { checkNotNull(request.body).writeTo(this) }.readUtf8()
                    if (requests.size == 1) throw IOException("Response lost")
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(201)
                        .message("Created")
                        .body("{}".toResponseBody())
                        .build()
                }.build()
        val online = flowOf(true)
        val api = ExerciseApi(ApiClient("https://example.test/api/v1", MemoryTokenStore(), http), online) {}
        val editor =
            ExerciseEditorViewModel(null, rig.reads, online, api::create, { _, _, _ -> error("must create") })
                .also { models += it }
        await { editor.online }
        editor.change { copy(name = "Sled") }
        var saved = false

        // When
        editor.save { error("the first response was lost") }
        await { editor.error == "Response lost" }
        editor.save { saved = true }
        await { saved }

        // Then
        val ids =
            requests.map {
                Json
                    .parseToJsonElement(it)
                    .jsonObject
                    .getValue("id")
                    .jsonPrimitive.content
            }
        assertEquals(2, ids.size)
        assertEquals(7, UUID.fromString(ids.first()).version())
        assertEquals(ids.first(), ids.last())
    }

    @Test
    fun should_allowDeleteOnlyForOwnedRows_when_openingDetails() {
        // Given
        rig.seedLibrary()
        val deletes = mutableListOf<Pair<String, Int>>()

        val pending = CompletableDeferred<Unit>()

        fun model(id: String) =
            ExerciseDetailViewModel(id, rig.reads, flowOf(WeightUnit.KG)) { key, version ->
                deletes += key to version
                pending.await()
            }.also { models += it }
        val catalogue = model(BENCH)
        val own = model(LANDMINE)
        await { catalogue.state.value?.exercise != null && own.state.value?.exercise != null }

        // When
        var removed = 0
        catalogue.delete(1) { error("cannot delete catalogue") }
        own.delete(1) { removed++ }
        own.delete(2) { error("duplicate delete") }
        pending.complete(Unit)

        // Then
        await { removed == 1 }
        assertEquals(listOf(LANDMINE to 1), deletes)
        assertEquals("Gym", catalogue.state.value?.place)
        assertEquals(
            82.5,
            catalogue.state.value
                ?.last
                ?.sets
                ?.single()
                ?.set
                ?.weightKg,
        )
    }

    @Test
    fun should_explainWhyEditIsUnavailable_when_theRowIsMissingOrCatalogue() {
        // Given
        rig.seedLibrary()

        fun open(id: String) =
            ExerciseEditorViewModel(id, rig.reads, flowOf(true), { _, _ -> error("must not create") }, { _, _, _ ->
                error("must not update")
            }).also { models += it }

        // When
        val missing = open("missing")
        val catalogue = open(BENCH)
        await { missing.unavailable != null && catalogue.unavailable != null }
        missing.save { error("must not save") }
        catalogue.save { error("must not save") }

        // Then
        assertEquals(MISSING_EXERCISE, missing.unavailable)
        assertEquals(CATALOGUE_READ_ONLY, catalogue.unavailable)
        assertEquals(null, missing.draft)
        assertEquals(null, catalogue.draft)
        assertFalse(missing.canSave)
        assertFalse(catalogue.canSave)
    }

    @Test
    fun should_showTheOfflineRefusalAndAllowRetry_when_deletingMine() {
        // Given
        rig.seedLibrary()
        val online = MutableStateFlow(false)
        var removed = 0
        val detail =
            ExerciseDetailViewModel(LANDMINE, rig.reads, flowOf(WeightUnit.KG)) { _, _ ->
                if (!online.value) throw OfflineException(EXERCISE_NEEDS_CONNECTION)
            }.also { models += it }
        await { detail.state.value?.exercise != null }

        // When
        detail.delete(2) { removed++ }
        await { detail.error != null }

        // Then
        assertEquals(EXERCISE_NEEDS_CONNECTION, detail.error)
        assertEquals(0, removed)
        assertFalse(detail.deleting)
        online.value = true
        detail.delete(2) { removed++ }
        await { removed == 1 }
        assertEquals(null, detail.error)
    }
}
