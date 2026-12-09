package com.reprise.app.conflict

import com.reprise.core.symptom.summariseIssue
import com.reprise.core.symptom.summariseSymptom
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The PWA's `ENTITY_NOUNS`, except a workout session is a "session", as frame 07 says it. */
fun nounFor(entityType: String): String =
    when (entityType) {
        "ROUTINE" -> "routine"
        "WORKOUT_SESSION" -> "session"
        "PLACE" -> "place"
        "SYMPTOM_ENTRY" -> "symptom"
        "SYMPTOM_ISSUE" -> "symptom issue"
        else -> "record"
    }

data class Choice(
    val label: String,
    val keepMine: Boolean,
)

data class Wording(
    val headline: String,
    val showLocal: Boolean,
    val showServer: Boolean,
    val choices: List<Choice>,
)

/**
 * What this conflict is, in the user's terms. Port of `wordingFor` in
 * `web/src/components/ConflictBanner.tsx`: [operation] says whether the user's own change was a
 * delete, and a `DELETED` reason means the row is gone, so keeping your copy makes a second one.
 */
fun wordingFor(
    reason: String,
    operation: String,
    noun: String,
): Wording {
    val deleted = reason == "DELETED"
    return when {
        operation == "DELETE" && deleted -> {
            Wording(
                "You deleted this $noun, and it was already deleted somewhere else.",
                showLocal = false,
                showServer = false,
                choices = listOf(Choice("Accept the deletion", keepMine = false)),
            )
        }

        operation == "DELETE" -> {
            Wording(
                "You deleted this $noun, and it changed on the server since.",
                showLocal = false,
                showServer = true,
                choices = listOf(Choice("Delete it anyway", true), Choice("Keep the server's copy", false)),
            )
        }

        deleted -> {
            Wording(
                "This $noun was deleted somewhere else while you were editing it.",
                showLocal = true,
                showServer = false,
                choices = listOf(Choice("Keep mine as a new $noun", true), Choice("Accept the deletion", false)),
            )
        }

        reason == "REOPEN_WINDOW_CLOSED" -> {
            Wording(
                "This $noun was completed more than 48 hours before it was reopened, so the server kept it completed.",
                showLocal = false,
                showServer = false,
                // No plain "Keep mine": the server would refuse the same reopen again.
                choices =
                    listOf(
                        Choice("Keep my changes, left completed", true),
                        Choice("Keep the server copy", false),
                    ),
            )
        }

        else -> {
            Wording(
                "This $noun changed in two places.",
                showLocal = true,
                showServer = true,
                choices = listOf(Choice("Keep mine", true), Choice("Keep theirs", false)),
            )
        }
    }
}

private val SESSION_DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

private fun JsonElement?.text(key: String): String? =
    (
        (this as? JsonObject)?.get(
            key,
        ) as? JsonPrimitive
    )?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

private fun day(
    value: String?,
    format: DateTimeFormatter,
): String? = value?.let { runCatching { LocalDate.parse(it).format(format) }.getOrDefault(it) }

/**
 * One line naming a copy: a session by its routine and day (frame 07), a symptom and an issue as `core`'s
 * `summariseSymptom` and `summariseIssue` do, anything else by its name.
 */
fun summaryOf(
    entityType: String,
    payload: JsonElement?,
    routineName: String?,
): String =
    when (entityType) {
        "WORKOUT_SESSION" -> {
            listOfNotNull(
                routineName,
                day(payload.text("performedOn"), SESSION_DAY),
            ).joinToString(", ").ifEmpty { "Session" }
        }

        "SYMPTOM_ENTRY" -> {
            summariseSymptom(payload)
        }

        "SYMPTOM_ISSUE" -> {
            summariseIssue(payload)
        }

        else -> {
            payload.text("name") ?: payload.toString()
        }
    }

/** Frame 07's "Exercises · sets": "5 · 17", or null for a copy with no exercises. */
fun exercisesAndSets(payload: JsonElement?): String? {
    val exercises = (payload as? JsonObject)?.get("exercises") as? JsonArray ?: return null
    val sets = exercises.sumOf { ((it as? JsonObject)?.get("sets") as? JsonArray)?.size ?: 0 }
    return "${exercises.size} · $sets"
}
