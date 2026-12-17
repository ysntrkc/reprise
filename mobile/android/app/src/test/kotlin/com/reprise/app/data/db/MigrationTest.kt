package com.reprise.app.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), RepriseDatabase::class.java)

    @Test
    fun should_keepLegacyAttempts_when_version2AddsMutationIds() {
        // Given: an outbox row from before mutation ids, already attempted against base 7.
        helper.createDatabase("reprise-v2", 2).use {
            it.execSQL(
                """
                INSERT INTO outbox (entity_type, entity_id, operation, base_version, client_updated_at,
                    queued_at, payload, sent_stamps)
                VALUES ('ROUTINE', 'r1', 'UPSERT', 7, '2026-08-26T10:00:00Z',
                    '2026-08-26T10:00:00Z', '{}', '["2026-08-26T10:00:00Z"]')
                """.trimIndent(),
            )
        }

        // When / Then
        helper.runMigrationsAndValidate("reprise-v2", 3, true).use { db ->
            db.query("SELECT base_version, sent_stamps, mutation_id, sent_mutation_ids FROM outbox").use { row ->
                assertTrue(row.moveToFirst())
                assertEquals(7, row.getInt(0))
                assertEquals("[\"2026-08-26T10:00:00Z\"]", row.getString(1))
                assertTrue(row.isNull(2))
                assertTrue(row.isNull(3))
            }
        }
    }

    @Test
    fun should_keepTheMirrorAndAddPrefs_when_version1Upgrades() {
        // Given: a version 1 database holding a mirrored row
        helper.createDatabase("reprise", 1).use {
            it.execSQL(
                "INSERT INTO mirror (entity_type, id, updated_at, deleted_at, data) VALUES ('PLACE', 'p1', 'now', NULL, '{}')",
            )
        }

        // When
        val db = helper.runMigrationsAndValidate("reprise", 2, true)

        // Then: the row survives and the new table takes a value
        db.query("SELECT id FROM mirror").use { c ->
            assertEquals(true, c.moveToFirst()).also { assertEquals("p1", c.getString(0)) }
        }
        db.execSQL("INSERT INTO prefs (`key`, value) VALUES ('k', 'v')")
        db.close()
    }
}
