package com.reprise.app.symptom

import androidx.room.withTransaction
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.sync.versionOf
import com.reprise.app.session.data.uuidV7
import com.reprise.core.api.model.SymptomEntryPayload
import com.reprise.core.api.model.SymptomIssuePayload
import com.reprise.core.symptom.SymptomLink
import com.reprise.core.symptom.symptomQueuedAt
import com.reprise.core.symptom.validateSymptomEntry
import com.reprise.core.symptom.validateSymptomIssue
import com.reprise.core.symptom.withoutLink
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import com.reprise.core.text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Instant

private const val ENTRY = "SYMPTOM_ENTRY"
private const val ISSUE = "SYMPTOM_ISSUE"
private const val SESSION = "WORKOUT_SESSION"

/**
 * Three fractional digits match the PWA's `Date.toISOString()` and keep these stamps in instant
 * order when `OutboxDao.allOrdered` sorts them as text. `takeBatch` orders by parsed instant.
 */
private val STAMP: DateTimeFormatter =
    DateTimeFormatter
        .ofPattern(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        ).withZone(ZoneOffset.UTC)

private fun Instant.stamp(): String = STAMP.format(java.time.Instant.ofEpochMilli(toEpochMilliseconds()))

/** What a write answers: the ids it saved, or the form's field errors with nothing written. */
sealed interface SymptomResult {
    data class Saved(
        val id: String,
        val issueId: String? = null,
    ) : SymptomResult

    /** Keyed by field, as the form shows them; a new issue's own errors carry an `issue.` prefix. */
    data class Invalid(
        val errors: Map<String, String>,
    ) : SymptomResult
}

private fun SymptomEntryPayload.toJson(id: String) =
    JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "occurredOn" to JsonPrimitive(occurredOn),
            "bodyRegion" to JsonPrimitive(bodyRegion),
            "severity" to JsonPrimitive(severity),
            // Explicit nulls: a full replace must clear a removed link, not leave it to an absent key.
            "description" to JsonPrimitive(description),
            "relatedSessionId" to JsonPrimitive(relatedSessionId),
            "relatedExerciseId" to JsonPrimitive(relatedExerciseId),
            "customExerciseName" to JsonPrimitive(customExerciseName),
            "issueId" to JsonPrimitive(issueId),
        ),
    )

private fun SymptomIssuePayload.toJson(id: String) =
    JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "title" to JsonPrimitive(title),
            "bodyRegion" to JsonPrimitive(bodyRegion),
            "openedOn" to JsonPrimitive(openedOn),
            "resolvedOn" to JsonPrimitive(resolvedOn),
        ),
    )

/** The mirrored document as the editor's input shape; [version] is the row's own. */
internal fun JsonObject.asEntry(id: String) =
    SymptomEntryPayload(
        id = id,
        version = versionOf(this),
        occurredOn = text("occurredOn"),
        bodyRegion = text("bodyRegion"),
        severity = (this["severity"] as? JsonPrimitive)?.intOrNull,
        description = text("description"),
        relatedSessionId = text("relatedSessionId"),
        relatedExerciseId = text("relatedExerciseId"),
        customExerciseName = text("customExerciseName"),
        issueId = text("issueId"),
    )

private fun JsonObject.asIssue(id: String) =
    SymptomIssuePayload(
        id = id,
        version = versionOf(this),
        title = text("title"),
        bodyRegion = text("bodyRegion"),
        openedOn = text("openedOn"),
        resolvedOn = text("resolvedOn"),
    )

/**
 * Symptom writes, through the outbox. Port of `web/src/features/symptom/writes.ts`. Validation runs
 * before any write: a draft the push refuses `MALFORMED` dead-letters, so it must never be queued.
 * Each action is one transaction, the mirror row and its outbox entry together. An entry is queued
 * one millisecond behind a parent (a new issue, a session not yet sent) so the push applies it first.
 */
class SymptomWrites(
    private val db: RepriseDatabase,
    private val outbox: OutboxRepository,
    private val syncNow: () -> Unit,
    private val mintId: () -> String = ::uuidV7,
    /** The device's own calendar day, which "not in the future" and "close today" are judged against. */
    private val todayOf: (Instant) -> String = {
        java.time.Instant
            .ofEpochMilli(it.toEpochMilliseconds())
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .toString()
    },
) {
    /** Create (no id) or edit (id and the version the form was filled from) one entry. */
    suspend fun saveEntry(
        entry: SymptomEntryPayload,
        now: Instant,
    ): SymptomResult {
        val errors = validateSymptomEntry(entry, todayOf(now))
        if (errors.isNotEmpty()) return SymptomResult.Invalid(errors)
        val id = writeEntryTx(entry, now)
        syncNow()
        return SymptomResult.Saved(id)
    }

    /** Both rows, or neither; the entry is queued behind its new issue. [entry] must name no issue. */
    suspend fun saveEntryWithNewIssue(
        entry: SymptomEntryPayload,
        issue: SymptomIssuePayload,
        now: Instant,
    ): SymptomResult {
        require(entry.issueId == null) { "Entry already names an issue" }
        val errors =
            validateSymptomEntry(entry, todayOf(now)) +
                validateSymptomIssue(issue).mapKeys { "issue.${it.key}" }
        if (errors.isNotEmpty()) return SymptomResult.Invalid(errors)
        val ids =
            db.withTransaction {
                val issueId = writeIssue(issue, now)
                writeEntry(entry.copy(issueId = issueId), now) to issueId
            }
        syncNow()
        return SymptomResult.Saved(ids.first, ids.second)
    }

    suspend fun saveIssue(
        issue: SymptomIssuePayload,
        now: Instant,
    ): SymptomResult {
        val errors = validateSymptomIssue(issue)
        if (errors.isNotEmpty()) return SymptomResult.Invalid(errors)
        val id = db.withTransaction { writeIssue(issue, now) }
        syncNow()
        return SymptomResult.Saved(id)
    }

    /** Close an issue today. */
    suspend fun closeIssue(
        id: String,
        now: Instant,
    ) = setResolved(id, todayOf(now), now)

    suspend fun reopenIssue(
        id: String,
        now: Instant,
    ) = setResolved(id, null, now)

    suspend fun deleteEntry(
        id: String,
        now: Instant,
    ) = tombstone(ENTRY, id, now)

    suspend fun deleteIssue(
        id: String,
        now: Instant,
    ) = tombstone(ISSUE, id, now)

    /** Clears the one field [link] names and saves; everything else is resent as it is. */
    suspend fun removeLink(
        id: String,
        link: SymptomLink,
        now: Instant,
    ): SymptomResult = saveEntry(storedEntry(id).withoutLink(link), now)

    /** Points [link] at [targetId] instead; the other two links are left exactly as they are. */
    suspend fun chooseLink(
        id: String,
        link: SymptomLink,
        targetId: String,
        now: Instant,
    ): SymptomResult {
        val cleared = storedEntry(id).withoutLink(link)
        val chosen =
            when (link) {
                SymptomLink.SESSION -> cleared.copy(relatedSessionId = targetId)
                SymptomLink.EXERCISE -> cleared.copy(relatedExerciseId = targetId)
                SymptomLink.ISSUE -> cleared.copy(issueId = targetId)
            }
        return saveEntry(chosen, now)
    }

    private suspend fun setResolved(
        id: String,
        resolvedOn: String?,
        now: Instant,
    ): SymptomResult {
        val stored = checkNotNull(db.mirror().get(ISSUE, id)) { "No local issue $id" }
        return saveIssue(
            Json
                .parseToJsonElement(stored.data)
                .jsonObject
                .asIssue(id)
                .copy(resolvedOn = resolvedOn),
            now,
        )
    }

    private suspend fun storedEntry(id: String): SymptomEntryPayload {
        val stored = checkNotNull(db.mirror().get(ENTRY, id)) { "No local symptom $id" }
        return Json.parseToJsonElement(stored.data).jsonObject.asEntry(id)
    }

    private suspend fun writeEntryTx(
        entry: SymptomEntryPayload,
        now: Instant,
    ) = db.withTransaction { writeEntry(entry, now) }

    private suspend fun writeEntry(
        entry: SymptomEntryPayload,
        now: Instant,
    ): String {
        val id = entry.id ?: mintId()
        check(entry.id == null || db.mirror().get(ENTRY, id) != null) { "No local symptom $id" }
        val payload = entry.toJson(id)
        put(ENTRY, id, payload, entry.version, now)
        val queued = db.outbox().get(ENTRY, id) ?: return id
        val parents =
            listOfNotNull(
                entry.issueId?.let { db.outbox().get(ISSUE, it) },
                entry.relatedSessionId?.let { db.outbox().get(SESSION, it) },
            ).map { it.queuedAt }
        db.outbox().put(queued.copy(queuedAt = symptomQueuedAt(queued.queuedAt, parents)))
        return id
    }

    private suspend fun writeIssue(
        issue: SymptomIssuePayload,
        now: Instant,
    ): String {
        val id = issue.id ?: mintId()
        check(issue.id == null || db.mirror().get(ISSUE, id) != null) { "No local issue $id" }
        put(ISSUE, id, issue.toJson(id), issue.version, now)
        return id
    }

    private suspend fun put(
        type: String,
        id: String,
        payload: JsonObject,
        baseVersion: Int?,
        now: Instant,
    ) {
        val stamp = now.stamp()
        val data = JsonObject(payload + ("version" to JsonPrimitive(baseVersion ?: 0)))
        db.mirror().upsert(listOf(MirrorEntity(type, id, stamp, null, data.toString())))
        outbox.enqueue(
            OutboxMutation(
                entityType = type,
                entityId = id,
                operation = SyncOperation.UPSERT,
                baseVersion = baseVersion,
                clientUpdatedAt = stamp,
                payload = payload,
                queuedAt = stamp,
            ),
        )
    }

    /** An outbox DELETE at the row's own version. A missing row is a no-op: it may already be gone. */
    private suspend fun tombstone(
        type: String,
        id: String,
        now: Instant,
    ) {
        val existing = db.mirror().get(type, id) ?: return
        val stamp = now.stamp()
        db.withTransaction {
            db.mirror().delete(type, id)
            outbox.enqueue(
                OutboxMutation(
                    entityType = type,
                    entityId = id,
                    operation = SyncOperation.DELETE,
                    baseVersion = versionOf(Json.parseToJsonElement(existing.data).jsonObject),
                    clientUpdatedAt = stamp,
                    queuedAt = stamp,
                ),
            )
        }
        syncNow()
    }
}
