package com.reprise.app.session.data

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MirrorReadsTest {
    private lateinit var db: RepriseDatabase
    private lateinit var reads: MirrorReads

    @Before
    fun setUp() {
        db = inMemoryDb()
        reads = MirrorReads(db.mirror())
    }

    @After
    fun tearDown() = db.close()

    private suspend fun seed(
        type: String,
        vararg rows: Pair<String, String>,
    ) = db.mirror().upsert(rows.map { (id, data) -> MirrorEntity(type, id, "2026-11-14T10:00:00Z", null, data) })

    private fun session(
        day: String,
        version: Int,
    ) = """{"performedOn":"$day","status":"COMPLETED","exercises":[],"version":$version}"""

    @Test
    fun should_parseSessionsWithTheirVersionAndCountTheRest_when_historyIsRead() =
        runTest {
            // Given: two sessions, one that is not a session, one that is not JSON
            seed(
                "WORKOUT_SESSION",
                "s1" to session("2026-11-10", 3),
                "s2" to session("2026-11-12", 1),
                "bad" to """{"performedOn":42}""",
                "broken" to "{not json",
            )

            // When
            val history = reads.sessions().first()

            // Then: newest first, the version from the document, and both bad rows counted
            assertEquals(listOf("s2" to 1, "s1" to 3), history.entries.map { it.id to it.version })
            assertEquals(2, history.unreadable)
        }

    @Test
    fun should_parseExercisesAndCountTheUnreadable_when_theLibraryIsRead() =
        runTest {
            // Given
            seed(
                "EXERCISE",
                "e1" to """{"name":"Bench","equipment":"barbell","version":4}""",
                "e2" to """{"name":""}""",
                "e3" to "[]",
            )

            // When
            val library = reads.exercises().first()

            // Then
            assertEquals(listOf("Bench" to 4), library.items.map { it.name to it.version })
            assertEquals(2, library.unreadable)
        }

    @Test
    fun should_listActivePlacesByNameWithTheirRack_when_archivedOnesAreLeftOut() =
        runTest {
            // Given: names that sort differently by code point and by ICU (lower case, accent)
            seed(
                "PLACE",
                "p1" to """{"name":"zone","archived":false,"mode":"INFERRED","version":2}""",
                "p2" to
                    """{"name":"Élan","mode":"DESCRIBED","equipment":[{"kind":"LOADABLE_DUMBBELL","mode":"COUNT","baseKg":2,"implementCount":2,"plates":[{"sizeKg":2,"count":4}]}]}""",
                "p3" to """{"name":"Attic","archived":true}""",
                "p4" to """{"name":"Basement"}""",
            )

            // When
            val active = reads.places().first()
            val all = reads.places(includeArchived = true).first()

            // Then
            assertEquals(listOf("Basement", "Élan", "zone"), active.map { it.name })
            assertEquals(listOf("p4", "p2", "p1", "p3"), all.map { it.id })
            val elan = active[1]
            assertEquals(true, elan.described)
            assertEquals(false, active[2].described)
            assertEquals(1, elan.equipment.size)
            assertEquals(2, active[2].version)
            assertEquals(true, all.last().archived)
        }

    @Test
    fun should_listActiveRoutinesByName_when_archivedOnesAreLeftOut() =
        runTest {
            // Given
            seed(
                "ROUTINE",
                "r1" to """{"name":"push","exercises":[]}""",
                "r2" to """{"name":"Legs","exercises":[],"archived":true}""",
                "r3" to """{"name":"Pull","exercises":[],"version":5}""",
                "broken" to "nope",
            )

            // When
            val active = reads.routines().first()
            val all = reads.routines(includeArchived = true).first()

            // Then
            assertEquals(listOf("r3" to 5, "r1" to 0), active.map { it.id to it.version })
            assertEquals(listOf("r3", "r1", "r2"), all.map { it.id })
        }

    @Test
    fun should_handCompositionTheRawRowsAndTheUnit_when_startMirrorsAreRead() =
        runTest {
            // Given
            seed("WORKOUT_SESSION", "s1" to session("2026-11-10", 3), "broken" to "{not json")
            seed("PLACE", "p1" to """{"name":"Gym","version":1}""")
            seed("EXERCISE", "e1" to """{"name":"Bench","version":4}""")

            // When
            val mirrors = reads.startMirrors(flowOf(WeightUnit.LB)).first()

            // Then: documents as stored (composition reads them whole), the unreadable left out
            assertEquals(listOf("s1"), mirrors.sessions.map { it.id })
            assertEquals(3, mirrors.sessions.single().version)
            assertEquals(listOf("p1"), mirrors.places.map { it.id })
            assertEquals(listOf("e1"), mirrors.exercises.map { it.id })
            assertEquals(WeightUnit.LB, mirrors.unit)
        }

    @Test
    fun should_readTheMirrorOffTheMainThread_when_collectedOnIt() {
        // Given: every write re-reads and re-parses whole types; on Main that is a stall per logged set
        val real = db.mirror()
        var readOn: Thread? = null
        val watched =
            object : com.reprise.app.data.db.MirrorDao by real {
                override fun observe(entityType: String) =
                    flow {
                        readOn = Thread.currentThread()
                        emitAll(real.observe(entityType))
                    }
            }

        // When: collected from the main thread, as a view model's scope does
        kotlinx.coroutines.runBlocking { MirrorReads(watched).exercises().first() }

        // Then
        assertNotEquals(Thread.currentThread(), readOn)
    }
}
