package com.reprise.app.place

import androidx.room.withTransaction
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.session.data.uuidV7
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.identityOf
import com.reprise.core.equipment.mergeRack
import com.reprise.core.equipment.parseRack
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import com.reprise.core.text
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

private const val TYPE = "PLACE"

/** The server's `@NotBlank @Size(max = 60)`: a name it refuses `MALFORMED` must never be queued. */
private const val NAME_MAX = 60

/** A native (kind, unit) the user explicitly removed: the wire shape of `removeNativeEquipment`. */
data class NativeRemoval(
    val kind: String,
    val unit: WeightUnit,
)

/** The four fields both the mirror row and the payload carry; `equipment` is the stored document. */
private data class PlaceDraft(
    val name: String,
    val archived: Boolean,
    val described: Boolean,
    val equipment: List<JsonElement>,
)

private fun keyOf(removal: JsonObject) = "${removal.text("kind")}|${removal.text("unit")}"

/**
 * Place writes, through the outbox because `PLACE` is pushable: a gym is named while standing in it
 * with no signal. Port of `web/src/features/place/writes.ts` and its `describePlace`; its comments
 * carry the reasoning. Every writer resends all four fields, so a rename never wipes a described rack.
 */
class PlaceWrites(
    private val db: RepriseDatabase,
    private val outbox: OutboxRepository,
    private val syncNow: () -> Unit,
    private val mintId: () -> String = ::uuidV7,
) {
    /** Always active and inferred, as the server's own create starts it. */
    suspend fun create(
        name: String,
        now: Instant,
    ): String = mintId().also { write(it, PlaceDraft(name, false, false, emptyList()), null, now) }

    /** [baseVersion] is the one the form was filled from, never re-read. */
    suspend fun rename(
        id: String,
        name: String,
        now: Instant,
        baseVersion: Int,
    ) = write(id, stored(id).copy(name = name), baseVersion, now)

    suspend fun archive(
        id: String,
        now: Instant,
        baseVersion: Int,
    ) = write(id, stored(id).copy(archived = true), baseVersion, now)

    /** Archiving is reversible (RULING 1 of the Places page). */
    suspend fun bringBack(
        id: String,
        now: Instant,
        baseVersion: Int,
    ) = write(id, stored(id).copy(archived = false), baseVersion, now)

    /**
     * The rack editor's writer. [equipment] is merged over the stored document ([mergeRack]), so
     * entries this client cannot read survive; the merged list decides the mode, empty is inferred.
     */
    suspend fun describe(
        id: String,
        equipment: List<RackEntry>,
        now: Instant,
        baseVersion: Int,
        removals: List<NativeRemoval> = emptyList(),
    ) {
        val current = stored(id)
        val removed = removals.map { "${it.kind}|${it.unit.label}" }
        val merged = mergeRack(JsonArray(current.equipment), equipment, removed)
        val commands =
            removals.map { JsonObject(mapOf("kind" to JsonPrimitive(it.kind), "unit" to JsonPrimitive(it.unit.label))) }
        write(id, current.copy(described = merged.isNotEmpty(), equipment = merged), baseVersion, now, commands)
    }

    private suspend fun stored(id: String): PlaceDraft {
        val row = checkNotNull(db.mirror().get(TYPE, id)) { "No local place $id" }
        val data = Json.parseToJsonElement(row.data).jsonObject
        return PlaceDraft(
            name = data.text("name").orEmpty(),
            archived = (data["archived"] as? JsonPrimitive)?.booleanOrNull == true,
            // A row written before V17 has no mode, and is inferred.
            described = data.text("mode") == "DESCRIBED",
            equipment = (data["equipment"] as? JsonArray).orEmpty(),
        )
    }

    private suspend fun write(
        id: String,
        draft: PlaceDraft,
        baseVersion: Int?,
        now: Instant,
        removals: List<JsonObject> = emptyList(),
    ) {
        val named = draft.name.isNotBlank() && draft.name.length <= NAME_MAX
        require(named) { "A place name takes 1 to $NAME_MAX characters" }
        val stamp = now.toString()
        val fields =
            mapOf(
                "name" to JsonPrimitive(draft.name),
                "archived" to JsonPrimitive(draft.archived),
                "mode" to JsonPrimitive(if (draft.described) "DESCRIBED" else "INFERRED"),
                "equipment" to JsonArray(draft.equipment),
            )
        db.withTransaction {
            val pending = outbox.pendingFor(TYPE, id)
            // A create still waiting to push has no stored rack to remove from, and the server refuses
            // removals on create: the mirror merge alone is the removal. (A first write, [create], has
            // no pending row and no removals, so it needs no test of its own here.)
            val creating = pending != null && pending.baseVersion == null
            // Pending removals survive a later write; a kind the final rack holds again cancels its own.
            val held = parseRack(JsonArray(draft.equipment)).map(::identityOf).toSet()
            val all = linkedMapOf<String, JsonObject>()
            ((pending?.payload as? JsonObject)?.get("removeNativeEquipment") as? JsonArray)
                .orEmpty()
                .filterIsInstance<JsonObject>()
                .plus(removals)
                .forEach { all[keyOf(it)] = it }
            val remove = if (creating) emptyList() else all.filterKeys { it !in held }.values.toList()
            val commands =
                buildMap {
                    put("nativeEquipmentVersion", JsonPrimitive(1))
                    if (remove.isNotEmpty()) put("removeNativeEquipment", JsonArray(remove))
                }
            val data = JsonObject(fields + ("version" to JsonPrimitive(baseVersion ?: 0)))
            db.mirror().upsert(listOf(MirrorEntity(TYPE, id, stamp, null, data.toString())))
            outbox.enqueue(
                OutboxMutation(
                    entityType = TYPE,
                    entityId = id,
                    operation = SyncOperation.UPSERT,
                    baseVersion = baseVersion,
                    clientUpdatedAt = stamp,
                    payload = JsonObject(fields + commands),
                    queuedAt = stamp,
                ),
            )
        }
        syncNow()
    }
}
