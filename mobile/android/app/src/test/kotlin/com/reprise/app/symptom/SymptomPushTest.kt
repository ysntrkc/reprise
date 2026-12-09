package com.reprise.app.symptom

import com.reprise.app.data.sync.NOW
import com.reprise.app.data.sync.SyncRig
import com.reprise.core.api.model.SymptomEntryPayload
import com.reprise.core.api.model.SymptomIssuePayload
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class SymptomPushTest {
    private val rig = SyncRig()

    @After
    fun tearDown() = rig.close()

    @Test
    fun should_pushIssueThenEntryWithTheirTypes_when_aSymptomWithANewIssueIsQueued() =
        runTest {
            // Given
            val ids = ArrayDeque(listOf("018f0000-0000-7000-8000-000000000001", "018f0000-0000-7000-8000-000000000002"))
            val writes =
                SymptomWrites(
                    rig.db,
                    rig.outbox,
                    syncNow = {},
                    mintId = { ids.removeFirst() },
                    todayOf = { "2026-11-25" },
                )
            writes.saveEntryWithNewIssue(
                SymptomEntryPayload(occurredOn = "2026-11-24", bodyRegion = "KNEE_LEFT", severity = 4),
                SymptomIssuePayload(title = "Knee", openedOn = "2026-11-20"),
                Instant.parse("2026-11-25T10:00:00Z"),
            )
            rig.pushAnswer(
                applied = listOf("018f0000-0000-7000-8000-000000000001", "018f0000-0000-7000-8000-000000000002"),
            )

            // When
            rig.engine.push(NOW)

            // Then
            val sent =
                rig
                    .pushBodies()
                    .single()
                    .getValue("mutations")
                    .jsonArray
                    .map { it.jsonObject }
            assertEquals(
                listOf("SYMPTOM_ISSUE", "SYMPTOM_ENTRY"),
                sent.map { it["entityType"]!!.jsonPrimitive.content },
            )
            assertTrue(sent.all { it["operation"]!!.jsonPrimitive.content == "UPSERT" && it["payload"] != null })
            assertTrue(
                rig.db
                    .outbox()
                    .allOrdered()
                    .isEmpty(),
            )
        }
}
