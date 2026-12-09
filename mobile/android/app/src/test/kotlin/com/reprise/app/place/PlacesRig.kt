package com.reprise.app.place

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.stop
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.settings.Preferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

/**
 * The places screens over an in-memory mirror and the real [PlaceWrites], at 15:30 UTC on 2026-11-14;
 * [writeFails] makes every place write throw.
 */
class PlacesRig {
    val db = inMemoryDb()
    val prefs = Preferences(db.prefs())
    val reads = MirrorReads(db.mirror())
    val now = Instant.parse("2026-11-14T15:30:00Z")
    var writeFails: Exception? = null
    private var minted = 900
    val writes =
        PlaceWrites(db, OutboxRepository(db), syncNow = {}, mintId = { "00000000-0000-7000-8000-000000000${minted++}" })

    private fun <T> guarded(block: suspend () -> T): suspend () -> T =
        {
            writeFails?.let { throw it }
            block()
        }

    private val made =
        lazy {
            PlacesViewModel(
                reads = reads,
                unit = prefs.unit,
                create = { name, at -> guarded { writes.create(name, at) }() },
                archive = { id, at, version -> guarded { writes.archive(id, at, version) }() },
                bringBack = { id, at, version -> guarded { writes.bringBack(id, at, version) }() },
                clock = { now },
            )
        }
    val viewModel by made

    var describeGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    private val rackMade = mutableMapOf<String, RackViewModel>()

    /** The rack editor of [placeId], made once per id. */
    fun rack(placeId: String) =
        rackMade.getOrPut(placeId) {
            RackViewModel(
                id = placeId,
                reads = reads,
                describe = { id, entries, at, version, removals ->
                    describeGate?.await()
                    guarded { writes.describe(id, entries, at, version, removals) }()
                },
                clock = { now },
            )
        }

    fun seed(
        type: String,
        id: String,
        data: String,
    ) = runBlocking { db.mirror().upsert(listOf(MirrorEntity(type, id, "2026-11-14T10:00:00Z", null, data))) }

    /** [equipment] is the stored `equipment` array, as JSON. */
    fun place(
        id: String,
        name: String,
        archived: Boolean = false,
        equipment: String? = null,
    ) = seed(
        "PLACE",
        id,
        """{"name":"$name","archived":$archived,"version":2""" +
            (equipment?.let { ""","mode":"DESCRIBED","equipment":$it""" } ?: ""","mode":"INFERRED"""") + "}",
    )

    fun exercise(
        id: String,
        name: String,
        equipment: String,
    ) = seed("EXERCISE", id, """{"name":"$name","equipment":"$equipment","version":1}""")

    /** A completed session at [placeId] lifting [weights] on [exerciseId]. */
    fun session(
        id: String,
        placeId: String,
        exerciseId: String,
        vararg weights: Double,
    ) = seed(
        "WORKOUT_SESSION",
        id,
        """{"performedOn":"2026-11-10","status":"COMPLETED","placeId":"$placeId","version":1,"exercises":[
        {"id":"x$id","exerciseId":"$exerciseId","orderIndex":0,"kind":"STRENGTH","bodyweight":false,"sets":[""" +
            weights
                .mapIndexed { i, w ->
                    """{"id":"s$id$i","setIndex":$i,"setType":"WORKING","reps":5,"weightKg":$w,"perSide":false,"completed":true}"""
                }.joinToString(",") + "]}]}",
    )

    fun stored(id: String): JsonObject? =
        runBlocking {
            db.mirror().get("PLACE", id)?.let { Json.parseToJsonElement(it.data).jsonObject }
        }

    fun places() = runBlocking { db.mirror().observe("PLACE").first() }

    fun close() {
        describeGate?.complete(Unit)
        if (made.isInitialized()) viewModel.stop()
        rackMade.values.forEach { it.stop() }
        db.close()
    }
}
