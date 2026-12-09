package com.reprise.app.session.today

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.stop
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.SessionWrites
import com.reprise.app.settings.Preferences
import com.reprise.core.api.model.IncomingShareResponse
import com.reprise.core.session.Session
import com.reprise.core.session.parseMirroredSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Instant

/**
 * A [TodayViewModel] over an in-memory mirror and the real [SessionWrites], at 15:30 UTC on
 * 2026-11-14. [createGate] holds a start until completed; [createFails] makes it throw.
 */
class TodayRig(
    now: Instant = NOW,
    zone: ZoneId = ZoneOffset.UTC,
) {
    val db = inMemoryDb()
    val outbox = OutboxRepository(db)
    val prefs = Preferences(db.prefs())
    val online = MutableStateFlow(true)
    val writes = SessionWrites(db, outbox, syncNow = {})
    var createFails: Exception? = null
    var createGate: CompletableDeferred<Unit>? = null
    var creates = 0
    var incoming: List<IncomingShareResponse> = emptyList()
    var incomingCalls = 0
    var incomingFails: Exception? = null
    private val seeded = mutableSetOf<String>()

    val viewModel =
        TodayViewModel(
            reads = MirrorReads(db.mirror()),
            unit = prefs.unit,
            waiting = db.outbox().observeCount(),
            online = online,
            create = { draft, at ->
                creates++
                createGate?.await()
                createFails?.let { throw it }
                writes.create(draft, at)
            },
            clock = { now },
            zone = zone,
            listIncoming = {
                incomingCalls++
                incomingFails?.let { throw it }
                incoming
            },
        )

    private fun seed(
        type: String,
        id: String,
        data: String,
    ) = runBlocking {
        seeded += id
        db.mirror().upsert(listOf(MirrorEntity(type, id, "2026-11-14T10:00:00Z", null, data)))
    }

    fun place(
        id: String,
        name: String,
        archived: Boolean = false,
    ) = seed("PLACE", id, """{"name":"$name","archived":$archived,"version":1}""")

    fun exercise(
        id: String,
        name: String,
        equipment: String = "barbell",
    ) = seed("EXERCISE", id, """{"name":"$name","equipment":"$equipment","version":1}""")

    /** [entries] is the routine's `exercises` array, as JSON. */
    fun routine(
        id: String,
        name: String,
        placeId: String? = null,
        entries: String = "[]",
        archived: Boolean = false,
    ) = seed(
        "ROUTINE",
        id,
        """{"name":"$name","placeId":${placeId?.let {
            "\"$it\""
        }},"archived":$archived,"exercises":$entries,"version":1}""",
    )

    /** [exercises] is the session's `exercises` array, as JSON. */
    fun session(
        id: String,
        performedOn: String,
        status: String = "COMPLETED",
        routineId: String? = null,
        placeId: String? = null,
        startedAt: String? = null,
        completedAt: String? = null,
        durationSeconds: Int? = null,
        exercises: String = "[]",
    ) = seed(
        "WORKOUT_SESSION",
        id,
        """{"performedOn":"$performedOn","status":"$status","routineId":${routineId.q()},"placeId":${placeId.q()},""" +
            """"startedAt":${startedAt.q()},"completedAt":${completedAt.q()},"durationSeconds":$durationSeconds,""" +
            """"exercises":$exercises,"version":1}""",
    )

    fun broken(id: String) = seed("WORKOUT_SESSION", id, "{not json")

    fun deleteRoutine(id: String) = runBlocking { db.mirror().delete("ROUTINE", id) }

    /** Sessions this test did not seed: what Start wrote. */
    fun created(): Map<String, Session> =
        runBlocking {
            db
                .mirror()
                .observe("WORKOUT_SESSION")
                .first()
                .filter { it.id !in seeded }
                .associate { it.id to parseMirroredSession(Json.parseToJsonElement(it.data).jsonObject)!! }
        }

    fun queued() = runBlocking { db.outbox().allOrdered().size }

    fun close() {
        createGate?.complete(Unit)
        // Stop the view model's reads before the database they read goes away.
        viewModel.stop()
        db.close()
    }

    companion object {
        val NOW: Instant = Instant.parse("2026-11-14T15:30:00Z")
    }
}

private fun String?.q() = this?.let { "\"$it\"" } ?: "null"
