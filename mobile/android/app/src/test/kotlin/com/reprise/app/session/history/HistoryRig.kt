package com.reprise.app.session.history

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.stop
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.settings.Preferences
import com.reprise.core.session.Session
import com.reprise.core.session.encodeSession
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Instant

/** A [HistoryViewModel] over an in-memory mirror, by default at 15:30 UTC on Saturday 2026-11-14. */
class HistoryRig(
    now: String = "2026-11-14T15:30:00Z",
    zone: ZoneId = ZoneOffset.UTC,
) {
    val db = inMemoryDb()
    val prefs = Preferences(db.prefs())

    private val made =
        lazy {
            HistoryViewModel(
                reads = MirrorReads(db.mirror()),
                unit = prefs.unit,
                clock = { Instant.parse(now) },
                zone = zone,
            )
        }
    val viewModel by made

    private fun seed(
        type: String,
        id: String,
        data: String,
    ) = runBlocking { db.mirror().upsert(listOf(MirrorEntity(type, id, "2026-11-14T10:00:00Z", null, data))) }

    fun place(
        id: String,
        name: String,
        archived: Boolean = false,
    ) = seed("PLACE", id, """{"name":"$name","archived":$archived,"version":1}""")

    fun routine(
        id: String,
        name: String,
        archived: Boolean = false,
    ) = seed("ROUTINE", id, """{"name":"$name","archived":$archived,"exercises":[],"version":1}""")

    fun exercise(
        id: String,
        name: String,
    ) = seed("EXERCISE", id, """{"name":"$name","equipment":"barbell","version":1}""")

    fun session(
        id: String,
        draft: Session,
    ) = seed("WORKOUT_SESSION", id, JsonObject(encodeSession(draft) + ("version" to JsonPrimitive(1))).toString())

    /** A row no parser can read. */
    fun broken(id: String) = seed("WORKOUT_SESSION", id, """{"performedOn":42}""")

    fun close() {
        if (made.isInitialized()) viewModel.stop()
        db.close()
    }
}
