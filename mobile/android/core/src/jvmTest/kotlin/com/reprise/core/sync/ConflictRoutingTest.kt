package com.reprise.core.sync

import com.reprise.core.contractCases
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class ConflictRoutingTest {
    private val json = Json

    @Test
    fun should_routeEveryRefusal_when_theSharedCasesRun() {
        contractCases("conflict-routing.json", "routeConflict").forEach { case ->
            // Given
            val name = case.getValue("name").jsonPrimitive.content
            val operation = SyncOperation.valueOf(case.getValue("operation").jsonPrimitive.content)

            // When
            val routing = routeConflict(case.getValue("reason").jsonPrimitive.content, operation)

            // Then
            val expected = json.decodeFromJsonElement<Routing>(case.getValue("expected"))
            assertEquals(expected, routing, name)
        }
    }

    @Test
    fun should_recogniseOnlyOwnEarlierPushes_when_theSharedCasesRun() {
        contractCases("conflict-routing.json", "ownEarlierPush").forEach { case ->
            // Given
            val name = case.getValue("name").jsonPrimitive.content
            val refusal = case.getValue("conflict") as JsonObject
            val conflict =
                PushConflict(
                    reason = refusal.getValue("reason").jsonPrimitive.content,
                    serverVersion = refusal["serverVersion"]?.jsonPrimitive?.int,
                    serverPayload = refusal["serverPayload"],
                    stampVersion = refusal["stampVersion"]?.jsonPrimitive?.intOrNull,
                    stampMutationId = refusal["stampMutationId"]?.jsonPrimitive?.contentOrNull,
                )
            val queued = case.getValue("queued") as JsonObject
            val mutation =
                OutboxMutation(
                    entityType = "ROUTINE",
                    entityId = "r1",
                    operation = SyncOperation.UPSERT,
                    baseVersion = queued["baseVersion"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.int,
                    clientUpdatedAt = queued.getValue("clientUpdatedAt").jsonPrimitive.content,
                    queuedAt = "2026-08-26T10:00:00Z",
                    sentStamps = queued["sentStamps"]?.jsonArray?.map { it.jsonPrimitive.content },
                    mutationId = queued["mutationId"]?.jsonPrimitive?.contentOrNull,
                    sentMutationIds = queued["sentMutationIds"]?.jsonArray?.map { it.jsonPrimitive.content },
                )

            // When
            val own = ownEarlierPush(conflict, mutation)

            // Then
            val expected: JsonElement = case.getValue("expected")
            if (expected is JsonNull) {
                assertEquals(null, own, name)
            } else {
                expected as JsonObject
                assertEquals(expected.getValue("serverVersion").jsonPrimitive.int, own?.serverVersion, name)
                assertEquals(
                    expected
                        .getValue("isThisRecord")
                        .jsonPrimitive.content
                        .toBoolean(),
                    own?.isThisRecord,
                    name,
                )
            }
        }
    }
}
