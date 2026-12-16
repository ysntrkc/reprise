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
    version = 3,
    // 2 adds `prefs`; 3 adds optional outbox mutation ids. Room derives the SQL from the schemas.
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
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
