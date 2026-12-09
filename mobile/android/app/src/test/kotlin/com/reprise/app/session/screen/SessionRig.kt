package com.reprise.app.session.screen

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.stop
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.SessionWrites
import com.reprise.app.settings.Preferences
import com.reprise.core.session.Session
import com.reprise.core.session.encodeSession
import com.reprise.core.session.parseMirroredSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

/**
 * A [SessionViewModel] over an in-memory mirror and the real [SessionWrites]. [now] is the clock
 * (start 15:38:12 UTC); [writeGate] holds an update until completed, and [writeFails] makes an update,
 * a completion, a reopen or a delete throw.
 */
class SessionRig(
    draft: Session,
    val id: String = uuid(500),
) {
    val db = inMemoryDb()
    val prefs = Preferences(db.prefs())
    val writes = SessionWrites(db, OutboxRepository(db), syncNow = {})
    var now: Instant = Instant.parse("2026-11-14T15:38:12Z")
    var writeGate: CompletableDeferred<Unit>? = null
    var writeFails: Exception? = null
    var updates = 0
    private var minted = 900

    init {
        seed(id, draft)
    }

    private val made =
        lazy {
            SessionViewModel(
                id = id,
                reads = MirrorReads(db.mirror()),
                prefs = prefs,
                update = { sessionId, updated, at, version ->
                    updates++
                    writeGate?.await()
                    writeFails?.let { throw it }
                    writes.update(sessionId, updated, at, version)
                },
                complete = { sessionId, at, version, effort ->
                    writeFails?.let { throw it }
                    writes.complete(sessionId, at, version, effort)
                },
                delete = { sessionId, at ->
                    writeFails?.let { throw it }
                    writes.delete(sessionId, at)
                },
                reopen = { sessionId, at, version ->
                    writeFails?.let { throw it }
                    writes.reopen(sessionId, at, version)
                },
                clock = { now },
                mintId = { uuid(minted++) },
            )
        }
    val viewModel by made

    fun seed(
        rowId: String,
        draft: Session,
        version: Int = 3,
    ) = runBlocking {
        val data = JsonObject(encodeSession(draft) + ("version" to JsonPrimitive(version)))
        db.mirror().upsert(
            listOf(MirrorEntity("WORKOUT_SESSION", rowId, "2026-11-14T15:00:00Z", null, data.toString())),
        )
    }

    fun exercise(
        id: String,
        name: String,
        equipment: String,
    ) = runBlocking {
        db.mirror().upsert(
            listOf(
                MirrorEntity(
                    "EXERCISE",
                    id,
                    "2026-11-14T10:00:00Z",
                    null,
                    """{"name":"$name","equipment":"$equipment"}""",
                ),
            ),
        )
    }

    /** A catalogue row with every field the picker and the detail sheet read. */
    fun catalogue(
        id: String,
        json: String,
    ) = runBlocking { db.mirror().upsert(listOf(MirrorEntity("EXERCISE", id, "2026-11-14T10:00:00Z", null, json))) }

    fun place(
        id: String,
        json: String,
    ) = runBlocking { db.mirror().upsert(listOf(MirrorEntity("PLACE", id, "2026-11-14T10:00:00Z", null, json))) }

    fun routine(
        id: String,
        json: String,
    ) = runBlocking { db.mirror().upsert(listOf(MirrorEntity("ROUTINE", id, "2026-11-14T10:00:00Z", null, json))) }

    /** The stored session, or null once deleted. */
    fun storedOrNull(): Session? =
        runBlocking {
            db
                .mirror()
                .get(
                    "WORKOUT_SESSION",
                    id,
                )?.let { parseMirroredSession(Json.parseToJsonElement(it.data).jsonObject) }
        }

    fun stored(): Session =
        runBlocking {
            parseMirroredSession(Json.parseToJsonElement(db.mirror().get("WORKOUT_SESSION", id)!!.data).jsonObject)!!
        }

    fun restTimer() = runBlocking { prefs.restTimer.first() }

    fun holdTimer() = runBlocking { prefs.holdTimer.first() }

    fun close() {
        writeGate?.complete(Unit)
        // Stop the view model's mirror reads before the database they read goes away.
        if (made.isInitialized()) viewModel.stop()
        db.close()
    }
}
