package com.reprise.app.session.data

import android.icu.text.Collator
import android.icu.util.ULocale
import com.reprise.app.data.db.MirrorDao
import com.reprise.app.data.sync.versionOf
import com.reprise.core.MirrorRow
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.parseRack
import com.reprise.core.equipment.unreadKinds
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.parseExercises
import com.reprise.core.place.Place
import com.reprise.core.session.HistoryView
import com.reprise.core.session.StartMirrors
import com.reprise.core.session.toHistory
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Names in the web's `localeCompare` order: ICU's root collation. Frozen, so it is safe to share. */
val NAME_ORDER: Comparator<String> =
    Collator.getInstance(ULocale.ROOT).freeze().let { icu ->
        Comparator { a, b -> icu.compare(a, b) }
    }

/** Parsed rows, and how many could not be read: shown on screen, never quietly dropped. */
data class Mirrored<T>(
    val items: List<T>,
    val unreadable: Int,
)

/** A place as its screens read it; [place] is what the rules take. */
data class MirroredPlace(
    val id: String,
    val version: Int,
    val name: String,
    val archived: Boolean,
    /** False until someone describes the equipment (`INFERRED`). */
    val described: Boolean,
    val equipment: List<RackEntry>,
    /** Kinds stored in a form this app cannot read: the rack editor never adds a second copy. */
    val unread: List<String> = emptyList(),
) {
    val place get() = Place(id, name, archived)
}

/**
 * The mirror as typed, live lists: every read goes through `core`'s parsers. The row's version lives
 * in its document, as [versionOf] reads it for the sync engine.
 */
class MirrorReads(
    private val dao: MirrorDao,
) {
    /** Rows of [type] whose document is a JSON object, and the count of those that are not. */
    internal fun rows(
        type: String,
        includeDeleted: Boolean = false,
    ): Flow<Mirrored<MirrorRow>> =
        (if (includeDeleted) dao.observeIncludingDeleted(type) else dao.observe(type))
            .map { entities ->
                val rows =
                    entities.map { entity ->
                        val data =
                            runCatching {
                                Json.parseToJsonElement(entity.data) as? JsonObject
                            }.getOrElse { if (it is SerializationException) null else throw it }
                        data?.let { MirrorRow(entity.id, it, versionOf(it), entity.updatedAt, entity.deletedAt) }
                    }
                Mirrored(rows.filterNotNull(), rows.count { it == null })
            }.flowOn(Dispatchers.Default) // every mirror write re-reads whole types; never parse them on Main

    fun sessions(): Flow<HistoryView> =
        rows("WORKOUT_SESSION").map { (rows, broken) ->
            toHistory(rows).let {
                it.copy(
                    unreadable =
                        it.unreadable + broken,
                )
            }
        }

    fun exercises(): Flow<Mirrored<CatalogueExercise>> =
        rows("EXERCISE").map { (rows, broken) ->
            parseExercises(rows).let { Mirrored(it, broken + rows.size - it.size) }
        }

    /** Active places by name; with [includeArchived], the archived ones after them. */
    fun places(includeArchived: Boolean = false): Flow<List<MirroredPlace>> =
        rows("PLACE").map { (rows) ->
            rows
                .map { row ->
                    MirroredPlace(
                        id = row.id,
                        version = row.version,
                        name = (row.data["name"] as? JsonPrimitive)?.content.orEmpty(),
                        archived = isArchived(row),
                        described = (row.data["mode"] as? JsonPrimitive)?.content == "DESCRIBED",
                        equipment = parseRack(row.data["equipment"]),
                        unread = unreadKinds(row.data["equipment"]),
                    )
                }.filter { includeArchived || !it.archived }
                .sortedWith(compareBy<MirroredPlace> { it.archived }.thenBy(NAME_ORDER) { it.name })
        }

    /** Routines stay documents: composition reads them whole. Active by name, archived after. */
    fun routines(includeArchived: Boolean = false): Flow<List<MirrorRow>> =
        rows("ROUTINE").map { (rows) ->
            rows
                .filter { includeArchived || !isArchived(it) }
                .sortedWith(
                    compareBy<MirrorRow> {
                        isArchived(it)
                    }.thenBy(NAME_ORDER) { (it.data["name"] as? JsonPrimitive)?.content.orEmpty() },
                )
        }

    /** The documents composition reads whole, with the account's unit (`StartMirrors` in the web). */
    fun startMirrors(unit: Flow<WeightUnit>): Flow<StartMirrors> =
        combine(rows("WORKOUT_SESSION"), rows("PLACE"), rows("EXERCISE"), unit) { sessions, places, exercises, u ->
            StartMirrors(sessions.items, places.items, exercises.items, u)
        }

    // A row written before the field existed has no key, and is active.
    private fun isArchived(row: MirrorRow) = (row.data["archived"] as? JsonPrimitive)?.booleanOrNull == true
}
