package com.reprise.app.settings

import com.reprise.app.data.db.DeadLetterEntity
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.mutation
import com.reprise.app.data.db.stop
import com.reprise.app.data.sync.SYNC_META_KEY
import com.reprise.app.data.sync.SyncOutcome
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/**
 * A [SettingsViewModel] over an in-memory database, with the network, the sync run, sign-out and
 * the unit change as switches the test sets. [syncGate], when set, holds the dialog's sync until
 * completed; [unitGate] holds the unit change likewise.
 */
class SettingsRig {
    val db = inMemoryDb()
    val outbox = OutboxRepository(db)
    val prefs = Preferences(db.prefs())
    val online = MutableStateFlow(true)
    val syncing = MutableStateFlow(false)
    var syncRequests = 0
    var runs = 0
    var runAnswer: () -> SyncOutcome? = { SyncOutcome(0, 0, emptyList()) }
    var syncGate: CompletableDeferred<Unit>? = null
    var signOuts = 0
    var signOutFails: Exception? = null
    val unitChanges = mutableListOf<WeightUnit>()
    var unitFails: Exception? = null
    var unitGate: CompletableDeferred<Unit>? = null
    val admin = MutableStateFlow(false)
    var counts = MoreCounts()
    val moreLoads = mutableListOf<Boolean>()

    val viewModel =
        SettingsViewModel(
            db = db,
            prefs = prefs,
            online = online,
            syncing = syncing,
            requestSync = { syncRequests++ },
            runSync = {
                runs++
                syncGate?.await()
                runAnswer()
            },
            signOut = {
                signOuts++
                signOutFails?.let { throw it }
            },
            changeUnit = { unit ->
                unitChanges += unit
                unitGate?.await()
                unitFails?.let { throw it }
                prefs.setUnit(unit)
            },
            isAdmin = admin,
            loadMore = { asAdmin ->
                moreLoads += asAdmin
                counts
            },
            today = { LocalDate.parse("2026-11-13") },
            zone = ZoneOffset.UTC,
            locale = Locale.UK,
        )

    fun queued(count: Int) = runBlocking { repeat(count) { outbox.enqueue(mutation(entityId = "q$it")) } }

    fun deadLetter() =
        runBlocking {
            db.deadLetters().insert(
                DeadLetterEntity(entityType = "ROUTINE", entityId = "d", reason = "R", detail = "d", raisedAt = "t"),
            )
        }

    fun meta(change: (MetaEntity) -> MetaEntity) =
        runBlocking { db.meta().put(change(db.meta().get(SYNC_META_KEY) ?: MetaEntity(key = SYNC_META_KEY))) }

    fun clearOutbox() =
        runBlocking { db.outbox().allOrdered().forEach { db.outbox().delete(it.entityType, it.entityId) } }

    fun close() {
        syncGate?.complete(Unit)
        unitGate?.complete(Unit)
        // Stop the view model's reads before the database they read goes away.
        viewModel.stop()
        db.close()
    }
}
