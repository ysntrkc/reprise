package com.reprise.core.sync

import com.reprise.core.contractCases
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class OutboxMergeTest {
    private fun mutation(element: kotlinx.serialization.json.JsonElement) =
        Json.decodeFromJsonElement<OutboxMutation>(element)

    @Test
    fun should_mergeEveryWrite_when_theSharedCasesRun() {
        contractCases("outbox-merge.json", "mergeMutation").forEach { case ->
            // Given
            val name = case.getValue("name").jsonPrimitive.content
            val pending = case.getValue("pending").takeIf { it !is JsonNull }?.let(::mutation)
            val incoming = mutation(case.getValue("incoming"))
            val expected = case.getValue("expected") as JsonObject

            // When
            val result = mergeMutation(pending, incoming)

            // Then
            when (expected.getValue("action").jsonPrimitive.content) {
                "drop" -> assertEquals(MergeResult.Drop, result, name)
                else -> assertEquals(MergeResult.Store(mutation(expected.getValue("mutation"))), result, name)
            }
        }
    }

    @Test
    fun should_returnANewRecord_when_mergingIntoAPendingOne() {
        // Given
        val pending = mutation(contractCases("outbox-merge.json", "mergeMutation")[1].getValue("pending"))
        val incoming = pending.copy(payload = null, clientUpdatedAt = "2026-08-26T11:00:00Z")

        // When
        val result = mergeMutation(pending, incoming) as MergeResult.Store

        // Then: the pending record is a value a concurrent reader may hold
        assertNotEquals(pending, result.mutation)
        assertEquals("2026-08-26T10:30:00Z", pending.inFlightSince)
    }
}
