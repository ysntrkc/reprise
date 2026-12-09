package com.reprise.app.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        MirrorEntity::class,
        OutboxEntity::class,
        ConflictEntity::class,
        DeadLetterEntity::class,
        MetaEntity::class,
        PrefEntity::class,
    ],
    version = 2,
    // 2 adds `prefs`; Room derives the SQL from the committed schemas.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
    // The schemas are committed (app/schemas): MigrationTest upgrades from each one.
    exportSchema = true,
)
abstract class RepriseDatabase : RoomDatabase() {
    abstract fun mirror(): MirrorDao

    abstract fun outbox(): OutboxDao

    abstract fun conflicts(): ConflictDao

    abstract fun deadLetters(): DeadLetterDao

    abstract fun meta(): MetaDao

    abstract fun prefs(): PrefDao
}
