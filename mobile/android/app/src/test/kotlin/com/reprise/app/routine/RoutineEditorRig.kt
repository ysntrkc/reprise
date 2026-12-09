package com.reprise.app.routine

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.PrefDao
import com.reprise.app.data.db.PrefEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.stop
import com.reprise.app.session.data.MirrorReads
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.routine.parseRoutine
import com.reprise.core.routine.routineDocument
import com.reprise.core.session.LoggingKind
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf
import kotlin.time.Instant

internal const val ROUTINE = "00000000-0000-7000-8000-0000000000a1"
internal const val EXERCISE = "00000000-0000-7000-8000-0000000000e1"

internal class RoutineEditorRig {
    private val db = inMemoryDb()
    val outbox = OutboxRepository(db)
    var draftWritesFail = false
    private val prefs = db.prefs()
    val drafts =
        RoutineDraftStore(
            object : PrefDao by prefs {
                override suspend fun put(row: PrefEntity) {
                    check(!draftWritesFail) { "Disk full" }
                    prefs.put(row)
                }

                override suspend fun delete(key: String) {
                    check(!draftWritesFail) { "Disk full" }
                    prefs.delete(key)
                }
            },
        )
    var nextId = ROUTINE
    private val writes = RoutineWrites(db, outbox, syncNow = {}, mintId = { nextId })

    fun stored(id: String) =
        runBlocking {
            db.mirror().get("ROUTINE", id)?.let { parseRoutine(Json.parseToJsonElement(it.data).jsonObject) }
        }

    fun pending() = runBlocking { outbox.pendingFor("ROUTINE", ROUTINE) }

    private val models = mutableListOf<RoutineEditorViewModel>()
    private val now = Instant.parse("2026-11-19T10:00:00Z")

    fun editor(
        id: String? = ROUTINE,
        day: String? = null,
        updated: Boolean = false,
        state: SavedStateHandle = SavedStateHandle(),
    ) = RoutineEditorViewModel(
        id,
        MirrorReads(db.mirror()),
        flowOf(WeightUnit.KG),
        writes,
        drafts,
        { now },
        state,
        day,
        updated,
    ).also { models += it }

    fun seed(
        draft: RoutineDraft,
        version: Int = 2,
    ) = runBlocking {
        val data = JsonObject(routineDocument(draft) + ("version" to JsonPrimitive(version)))
        db.mirror().upsert(listOf(MirrorEntity("ROUTINE", ROUTINE, now.toString(), null, data.toString())))
    }

    fun deleteRoutine() = runBlocking { db.mirror().delete("ROUTINE", ROUTINE) }

    fun catalogue() =
        runBlocking {
            val exercise = """{"name":"Bench press","equipment":"barbell","defaultKind":"STRENGTH","version":1}"""
            db.mirror().upsert(listOf(MirrorEntity("EXERCISE", EXERCISE, now.toString(), null, exercise)))
        }

    fun close() {
        models.forEach { it.stop() }
        db.close()
    }
}

internal fun lift(missing: Boolean = false) =
    RoutineEntry(
        "lift",
        customName = "Deadlift",
        orderIndex = 0,
        kind = LoggingKind.STRENGTH,
        targetSets = 3.0,
        targetSetReps = if (missing) listOf("5", "5", "") else null,
        targetReps = if (missing) null else "5",
        targetWeightKg = if (missing) null else 140.0,
        targetSetWeightsKg = if (missing) listOf(140.0, 145.0, 150.0) else null,
        targetRestSeconds = 180.0,
        note = "Brace, bar over mid-foot",
    )

internal fun awaitEditor(condition: () -> Boolean) {
    val until = System.nanoTime() + 5_000_000_000
    while (!condition() && System.nanoTime() < until) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(5)
    }
    assertTrue(condition())
}
