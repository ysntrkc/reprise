package com.reprise.app.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The harness 55b's first migration lands in. Version 1 only today: the database built from the
 * exported `app/schemas/.../1.json` must be the one Room opens, with its rows intact. A migration adds
 * one test here: create at N, write rows, `runMigrationsAndValidate(N + 1, …)`, read them back.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), RepriseDatabase::class.java)

    @Test
    fun should_openTheExportedSchemaWithItsRows_when_roomOpensVersion1() {
        // Given: a database created from the committed version 1 schema, holding one meta row
        helper.createDatabase(DB_NAME, 1).use {
            it.execSQL("INSERT INTO meta (`key`, server_time_offset_ms, client_id) VALUES ('sync', 0, 'device-1')")
        }

        // When: Room opens it, which fails if the live entities no longer match version 1
        val db =
            Room
                .databaseBuilder(
                    InstrumentationRegistry.getInstrumentation().targetContext,
                    RepriseDatabase::class.java,
                    DB_NAME,
                ).build()

        // Then
        val meta = runBlocking { db.meta().get("sync") }
        db.close()
        assertEquals("device-1", meta?.clientId)
    }

    private companion object {
        const val DB_NAME = "migration-test"
    }
}
