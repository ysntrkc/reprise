package com.reprise.app.place

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.parseRack
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

/** Port of `web/src/features/place/writes.test.ts`. */
@RunWith(RobolectricTestRunner::class)
class PlaceWritesTest {
    private lateinit var db: RepriseDatabase
    private lateinit var outbox: OutboxRepository
    private lateinit var writes: PlaceWrites
    private var syncs = 0
    private val ids = ArrayDeque(listOf(ID, "018f0000-0000-7000-8000-00000000000b"))

    @Before
    fun setUp() {
        db = inMemoryDb()
        outbox = OutboxRepository(db)
        writes = PlaceWrites(db, outbox, syncNow = { syncs++ }, mintId = { ids.removeFirst() })
    }

    @After
    fun tearDown() = db.close()

    private suspend inline fun <reified T : Throwable> assertRefused(crossinline block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("expected ${T::class.simpleName}, got $error", error is T)
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private suspend fun seed(
        equipment: List<JsonElement>? = null,
        mode: String? = "DESCRIBED",
        archived: Boolean = false,
        version: Int = 3,
    ) {
        val data =
            buildMap<String, JsonElement> {
                put("name", JsonPrimitive("Iron Vault"))
                put("archived", JsonPrimitive(archived))
                mode?.let { put("mode", JsonPrimitive(it)) }
                equipment?.let { put("equipment", JsonArray(it)) }
                put("version", JsonPrimitive(version))
            }
        db.mirror().upsert(listOf(MirrorEntity("PLACE", ID, NOW, null, JsonObject(data).toString())))
    }

    private suspend fun row() = db.mirror().get("PLACE", ID)?.let { json(it.data) }

    private suspend fun queued() = outbox.pendingFor("PLACE", ID)

    private suspend fun payload() = queued()!!.payload!!.jsonObject

    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content

    private fun edited(entry: JsonObject): List<RackEntry> = parseRack(JsonArray(listOf(entry)))

    private val barbell = json("""{"kind":"BARBELL","mode":"PLENTIFUL","baseKg":20,"implementCount":1,"stepKg":2.5}""")
    private val lbBar = json("""{"kind":"BARBELL","mode":"COUNT","unit":"lb","base":45,"implementCount":1}""")
    private val kgNative = json("""{"kind":"BARBELL","mode":"COUNT","unit":"kg","base":20,"implementCount":1}""")
    private val lbDb = json("""{"kind":"FIXED_DUMBBELL","mode":"COUNT","unit":"lb","base":0,"implementCount":2}""")
    private val future = json("""{"kind":"CABLE","mode":"TIERED","unit":"stone","extra":true}""")
    private val rmBar = NativeRemoval("BARBELL", WeightUnit.LB)
    private val rmBarJson = json("""{"kind":"BARBELL","unit":"lb"}""")
    private val rmDbJson = json("""{"kind":"FIXED_DUMBBELL","unit":"lb"}""")

    private suspend fun removals() = payload()["removeNativeEquipment"]?.jsonArray.orEmpty()

    // --- create

    @Test
    fun should_queueAnActiveInferredPlaceWithNoEquipment_when_aPlaceIsCreatedOffline() =
        runTest {
            // Given / When
            val id = writes.create("Iron Vault", Instant.parse(NOW))

            // Then: the minted id, the row at version 0, the UPSERT asserting a new row, the marker, a sync
            assertEquals(ID, id)
            val row = row()!!
            assertEquals("Iron Vault", row.text("name"))
            assertEquals("false", row.text("archived"))
            assertEquals("INFERRED", row.text("mode"))
            assertEquals(JsonArray(emptyList()), row["equipment"])
            assertEquals("0", row.text("version"))
            val pending = queued()!!
            assertEquals("UPSERT", pending.operation.name)
            assertNull(pending.baseVersion)
            assertEquals(NOW, pending.clientUpdatedAt)
            assertEquals("1", payload().text("nativeEquipmentVersion"))
            assertFalse("removeNativeEquipment" in payload())
            assertFalse("version" in payload())
            assertEquals(1, syncs)
        }

    @Test
    fun should_mintADistinctUuidV7ForEachPlace_when_noIdSourceIsGiven() =
        runTest {
            // Given
            val real = PlaceWrites(db, outbox, syncNow = {})

            // When
            val first = real.create("A", Instant.parse(NOW))
            val second = real.create("B", Instant.parse(NOW))

            // Then
            assertTrue(
                first,
                Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(first),
            )
            assertTrue(first != second)
        }

    @Test
    fun should_refuseAndQueueNothing_when_theNameIsBlankOrTooLong() =
        runTest {
            // Given / When: the server's @NotBlank @Size(max = 60) would refuse it MALFORMED
            assertRefused<IllegalArgumentException> { writes.create("  ", Instant.parse(NOW)) }
            assertRefused<IllegalArgumentException> { writes.create("x".repeat(61), Instant.parse(NOW)) }
            seed()
            assertRefused<IllegalArgumentException> { writes.rename(ID, "", Instant.parse(NOW), baseVersion = 3) }

            // Then
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertEquals("Iron Vault", row()!!.text("name"))
            assertEquals(0, syncs)
        }

    @Test
    fun should_acceptSixtyCharacters_when_creating() =
        runTest {
            writes.create("x".repeat(60), Instant.parse(NOW))
            assertEquals(60, row()!!.text("name")!!.length)
        }

    // --- rename

    @Test
    fun should_queueTheCallersVersionAndKeepEverythingElse_when_renamingASyncedPlace() =
        runTest {
            // Given: the row at 5, the form filled at 3, archived and described
            seed(equipment = listOf(lbBar, future), archived = true, version = 5)

            // When
            writes.rename(ID, "North", Instant.parse(LATER), baseVersion = 3)

            // Then
            assertEquals(3, queued()!!.baseVersion)
            assertEquals("3", row()!!.text("version"))
            assertEquals("North", row()!!.text("name"))
            assertEquals("true", payload().text("archived"))
            assertEquals("DESCRIBED", payload().text("mode"))
            assertEquals(JsonArray(listOf(lbBar, future)), payload()["equipment"])
            assertEquals(JsonArray(listOf(lbBar, future)), row()!!["equipment"])
            assertEquals(1, syncs)
        }

    @Test
    fun should_readARowWrittenBeforeModeAndEquipmentAsInferredAndEmpty_when_renaming() =
        runTest {
            // Given
            seed(equipment = null, mode = null)

            // When
            writes.rename(ID, "North", Instant.parse(LATER), baseVersion = 3)

            // Then
            assertEquals("INFERRED", payload().text("mode"))
            assertEquals(JsonArray(emptyList()), payload()["equipment"])
            assertEquals("false", payload().text("archived"))
        }

    @Test
    fun should_keepTheOriginalBaseVersion_when_renamedTwiceBeforeItSyncs() =
        runTest {
            // Given
            seed()
            writes.rename(ID, "One", Instant.parse(NOW), baseVersion = 3)

            // When
            writes.rename(ID, "Two", Instant.parse(LATER), baseVersion = 4)

            // Then
            assertEquals(3, queued()!!.baseVersion)
            assertEquals("Two", payload().text("name"))
        }

    @Test
    fun should_throw_when_writingAPlaceThatIsNotThere() =
        runTest {
            assertRefused<IllegalStateException> { writes.rename(ID, "North", Instant.parse(NOW), baseVersion = 1) }
            assertRefused<IllegalStateException> { writes.archive(ID, Instant.parse(NOW), baseVersion = 1) }
            assertRefused<IllegalStateException> { writes.bringBack(ID, Instant.parse(NOW), baseVersion = 1) }
            assertRefused<IllegalStateException> {
                writes.describe(
                    ID,
                    emptyList(),
                    Instant.parse(NOW),
                    baseVersion = 1,
                )
            }
            assertNull(queued())
        }

    // --- archive, bring back

    @Test
    fun should_setArchivedAndResendTheName_when_archiving() =
        runTest {
            // Given
            seed(equipment = listOf(lbBar), version = 5)

            // When
            writes.archive(ID, Instant.parse(LATER), baseVersion = 2)

            // Then
            assertEquals("true", row()!!.text("archived"))
            assertEquals("Iron Vault", payload().text("name"))
            assertEquals("true", payload().text("archived"))
            assertEquals(2, queued()!!.baseVersion)
            assertEquals(JsonArray(listOf(lbBar)), payload()["equipment"])
            assertEquals(1, syncs)
        }

    @Test
    fun should_clearArchivedAndResendTheName_when_bringingBack() =
        runTest {
            // Given
            seed(archived = true, version = 5)

            // When
            writes.bringBack(ID, Instant.parse(LATER), baseVersion = 2)

            // Then
            assertEquals("false", row()!!.text("archived"))
            assertEquals("Iron Vault", payload().text("name"))
            assertEquals("false", payload().text("archived"))
            assertEquals(2, queued()!!.baseVersion)
        }

    // --- describe

    @Test
    fun should_storeTheEquipmentAsDescribed_when_describingAPlace() =
        runTest {
            // Given: archived, row at 5
            seed(equipment = null, mode = null, archived = true, version = 5)

            // When
            writes.describe(ID, edited(barbell), Instant.parse(LATER), baseVersion = 2)

            // Then
            assertEquals("DESCRIBED", row()!!.text("mode"))
            assertEquals(
                "BARBELL",
                row()!!["equipment"]!!
                    .jsonArray
                    .single()
                    .jsonObject
                    .text("kind"),
            )
            assertEquals("DESCRIBED", payload().text("mode"))
            assertEquals(row()!!["equipment"], payload()["equipment"])
            assertEquals("Iron Vault", payload().text("name"))
            assertEquals("true", payload().text("archived"))
            assertEquals(2, queued()!!.baseVersion)
            assertEquals(1, syncs)
        }

    @Test
    fun should_stayDescribed_when_aCarriedEntryRemains() =
        runTest {
            // Given: a native entry the editor omitted, which is never removed by omission
            seed(listOf(kgNative), mode = "INFERRED")

            // When
            writes.describe(ID, emptyList(), Instant.parse(LATER), baseVersion = 3)

            // Then
            assertEquals("DESCRIBED", row()!!.text("mode"))
            assertEquals(JsonArray(listOf(kgNative)), row()!!["equipment"])
            assertTrue(removals().isEmpty())
        }

    @Test
    fun should_beInferred_when_theMergedListIsEmpty() =
        runTest {
            // Given
            seed(listOf(lbBar))

            // When
            writes.describe(ID, emptyList(), Instant.parse(LATER), baseVersion = 3, removals = listOf(rmBar))

            // Then
            assertEquals("INFERRED", row()!!.text("mode"))
            assertEquals("INFERRED", payload().text("mode"))
        }

    // --- native removals (D7)

    @Test
    fun should_queueOnlyTheExplicitRemovalAndKeepCommandsOutOfTheMirror_when_removing() =
        runTest {
            // Given
            seed(listOf(lbBar, lbDb))

            // When
            writes.describe(ID, emptyList(), Instant.parse(LATER), baseVersion = 3, removals = listOf(rmBar))

            // Then
            assertEquals(listOf(rmBarJson), removals())
            assertEquals("1", payload().text("nativeEquipmentVersion"))
            assertEquals(JsonArray(listOf(lbDb)), payload()["equipment"])
            assertEquals(JsonArray(listOf(lbDb)), row()!!["equipment"])
            assertFalse("removeNativeEquipment" in row()!!)
            assertFalse("nativeEquipmentVersion" in row()!!)
        }

    @Test
    fun should_retainPendingRemoval_when_renamingOrArchivingAfterwards() =
        runTest {
            // Given
            seed(listOf(lbBar, lbDb))
            writes.describe(ID, emptyList(), Instant.parse(LATER), baseVersion = 3, removals = listOf(rmBar))

            // When / Then
            writes.rename(ID, "North", Instant.parse(LATER), baseVersion = 3)
            assertEquals(listOf(rmBarJson), removals())
            writes.archive(ID, Instant.parse(LATER), baseVersion = 3)
            assertEquals(listOf(rmBarJson), removals())
            assertEquals(JsonArray(listOf(lbDb)), payload()["equipment"])
        }

    @Test
    fun should_keepFirstRemoval_when_anotherKindIsRemovedLater() =
        runTest {
            // Given
            seed(listOf(lbBar, lbDb))
            writes.describe(ID, emptyList(), Instant.parse(LATER), baseVersion = 3, removals = listOf(rmBar))

            // When
            writes.describe(
                ID,
                emptyList(),
                Instant.parse(LATER),
                baseVersion = 3,
                removals = listOf(NativeRemoval("FIXED_DUMBBELL", WeightUnit.LB)),
            )

            // Then
            assertEquals(listOf(rmBarJson, rmDbJson), removals())
        }

    @Test
    fun should_cancelTheRemoval_when_theSameKindIsHeldAgain() =
        runTest {
            // Given
            seed(listOf(lbBar))
            writes.describe(ID, emptyList(), Instant.parse(LATER), baseVersion = 3, removals = listOf(rmBar))

            // When
            writes.describe(ID, edited(lbBar), Instant.parse(LATER), baseVersion = 3)

            // Then
            assertFalse("removeNativeEquipment" in payload())
            assertEquals(
                "BARBELL",
                payload()["equipment"]!!
                    .jsonArray
                    .single()
                    .jsonObject
                    .text("kind"),
            )
        }

    @Test
    fun should_dropAnIncomingKeyFromRemovals_when_bothAreGiven() =
        runTest {
            // Given
            seed(listOf(lbBar))

            // When
            writes.describe(ID, edited(lbBar), Instant.parse(LATER), baseVersion = 3, removals = listOf(rmBar))

            // Then
            assertFalse("removeNativeEquipment" in payload())
            assertEquals(1, payload()["equipment"]!!.jsonArray.size)
        }

    @Test
    fun should_sendNoRemovals_when_thePendingMutationIsStillTheCreate() =
        runTest {
            // Given: created and described offline, never pushed
            writes.create("Garage", Instant.parse(NOW))
            writes.describe(ID, edited(lbBar), Instant.parse(NOW), baseVersion = 0)

            // When
            writes.describe(ID, emptyList(), Instant.parse(LATER), baseVersion = 0, removals = listOf(rmBar))

            // Then: the server refuses removals on create; the mirror merge alone is the removal
            assertNull(queued()!!.baseVersion)
            assertFalse("removeNativeEquipment" in payload())
            assertEquals("1", payload().text("nativeEquipmentVersion"))
            assertEquals(JsonArray(emptyList()), payload()["equipment"])
        }

    @Test
    fun should_preserveUnknownEntries_when_renamingRemovingAndArchiving() =
        runTest {
            // Given
            seed(listOf(lbBar, future))

            // When
            writes.rename(ID, "North", Instant.parse(LATER), baseVersion = 3)
            writes.describe(ID, emptyList(), Instant.parse(LATER), baseVersion = 3, removals = listOf(rmBar))
            writes.archive(ID, Instant.parse(LATER), baseVersion = 3)

            // Then
            assertEquals(JsonArray(listOf(future)), payload()["equipment"])
            assertEquals(JsonArray(listOf(future)), row()!!["equipment"])
        }

    private companion object {
        const val ID = "018f0000-0000-7000-8000-00000000000a"
        const val NOW = "2026-09-08T10:00:00Z"
        const val LATER = "2026-09-08T10:05:00Z"
    }
}
