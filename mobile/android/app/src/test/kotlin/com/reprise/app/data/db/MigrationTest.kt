package com.reprise.app.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), RepriseDatabase::class.java)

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
