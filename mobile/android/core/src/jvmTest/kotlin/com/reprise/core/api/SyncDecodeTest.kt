package com.reprise.core.api

import com.reprise.core.api.model.ConflictResponse
import com.reprise.core.api.model.PullResponse
import com.reprise.core.api.model.PushResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncDecodeTest {
    // The server adds fields over time; an older app must keep decoding what it knows.
    private val json = Json { ignoreUnknownKeys = true }

    private fun resource(name: String) = checkNotNull(javaClass.getResource("/$name")) { name }.readText()

    @Test
    fun should_decodeEveryField_when_aPullPageArrives() {
        // Given
        val body = resource("sync-pull-page.json")

        // When
        val page = json.decodeFromString<PullResponse>(body)

        // Then
        assertEquals(
            "Gym",
            page.changes!!
                .single()
                .jsonObject
                .getValue("name")
                .jsonPrimitive.content,
        )
        assertEquals(
            "ROUTINE",
            page.deletions!!
                .single()
                .entityType!!
                .value,
        )
        assertEquals(true, page.hasMore)
        assertEquals("M3wyMDI2LTA4LTEwVDA2", page.nextCursor)
        assertEquals(listOf(PullResponse.OmittedTypes.SYMPTOM_ENTRY), page.omittedTypes)
    }

    @Test
    fun should_decodeTheServerCopy_when_aPushReturnsAConflict() {
        // Given
        val body = resource("sync-push-result.json")

        // When
        val result = json.decodeFromString<PushResponse>(body)

        // Then
        val conflict = result.conflicts!!.single()
        assertEquals(ConflictResponse.Reason.VERSION_MISMATCH, conflict.reason)
        assertEquals(3, conflict.serverVersion)
        assertTrue(conflict.serverPayload!!.jsonObject.containsKey("id"))
        assertEquals(1, result.applied!!.size)
    }
}
