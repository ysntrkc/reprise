package com.reprise.core.exercise

import com.reprise.core.MirrorRow
import com.reprise.core.Refused
import com.reprise.core.lenient
import com.reprise.core.requiredString
import com.reprise.core.session.LoggingKind
import com.reprise.core.string
import com.reprise.core.strings
import kotlinx.serialization.Serializable

/*
 * One mirrored exercise, narrowed: what the picker, the swap list and every screen naming an exercise
 * read. Port of `web/src/features/exercise/catalogue.ts`.
 */

/** [id] and [version] come from the row; [ownerId] is null on a catalogue row and the user's id on their own. */
@Serializable
data class CatalogueExercise(
    val id: String,
    val name: String,
    val force: String? = null,
    val level: String? = null,
    val mechanic: String? = null,
    val equipment: String? = null,
    val category: String? = null,
    val primaryMuscles: List<String> = emptyList(),
    val secondaryMuscles: List<String> = emptyList(),
    val instructions: List<String> = emptyList(),
    val source: String? = null,
    val ownerId: String? = null,
    val defaultKind: LoggingKind = LoggingKind.STRENGTH,
    val licenseCode: String? = null,
    val licenseAuthor: String? = null,
    val sourceUrl: String? = null,
    /** Relative image names such as `Barbell_Squat/0.jpg`. */
    val imagePaths: List<String> = emptyList(),
    val version: Int,
)

/**
 * Null for a row this client cannot read: no name, or a field of the wrong type. Unknown fields are
 * ignored, so a server that adds one does not make every row unreadable. A read projection only:
 * `exercises` is pull-only and nothing writes the parsed value back.
 */
fun parseExercise(row: MirrorRow): CatalogueExercise? =
    lenient {
        val data = row.data
        val name = data.requiredString("name").ifEmpty { throw Refused() }
        val kind = data.string("defaultKind")
        CatalogueExercise(
            id = row.id,
            name = name,
            force = data.string("force"),
            level = data.string("level"),
            mechanic = data.string("mechanic"),
            equipment = data.string("equipment"),
            category = data.string("category"),
            primaryMuscles = data.strings("primaryMuscles").orEmpty(),
            secondaryMuscles = data.strings("secondaryMuscles").orEmpty(),
            instructions = data.strings("instructions").orEmpty(),
            source = data.string("source"),
            ownerId = data.string("ownerId"),
            defaultKind = LoggingKind.entries.firstOrNull { it.name == kind } ?: LoggingKind.STRENGTH,
            licenseCode = data.string("licenseCode"),
            licenseAuthor = data.string("licenseAuthor"),
            sourceUrl = data.string("sourceUrl"),
            imagePaths = data.strings("imagePaths").orEmpty(),
            version = row.version,
        )
    }

/** Every readable row; an unreadable one is skipped. */
fun parseExercises(rows: List<MirrorRow>): List<CatalogueExercise> = rows.mapNotNull(::parseExercise)
