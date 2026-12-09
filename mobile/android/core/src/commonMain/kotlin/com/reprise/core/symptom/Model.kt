package com.reprise.core.symptom

import com.reprise.core.api.model.SymptomEntryPayload
import com.reprise.core.api.model.SymptomIssuePayload
import com.reprise.core.exercise.jsTrim

/*
 * The web's zod schemas (`features/symptom/model.ts`), message for message. Errors are keyed by the
 * top-level field and keep the first message for each, which is what the form shows. A missing or
 * unknown required field stops the cross-field rules, as it does in zod; a too-long or malformed one
 * does not.
 */

private const val EDIT_NEEDS_VERSION = "An edit needs its id and version"
private val digits = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

private class Errors {
    val map = linkedMapOf<String, String>()
    var aborted = false

    fun add(
        key: String,
        message: String,
    ) {
        map.putIfAbsent(key, message)
    }

    fun required(key: String) {
        add(key, "Required")
        aborted = true
    }

    fun region(
        key: String,
        value: String,
    ) {
        if (value in BODY_REGIONS) return
        add(key, "Invalid enum value. Expected ${BODY_REGIONS.joinToString(" | ") { "'$it'" }}, received '$value'")
        aborted = true
    }

    fun date(
        key: String,
        value: String,
    ) {
        if (!digits.matches(value)) {
            add(key, "Invalid")
        } else if (!isRealDate(value)) {
            add(key, "Enter a calendar date")
        }
    }

    fun optionalUuid(
        key: String,
        value: String?,
    ) {
        if (value != null && !uuid.matches(value)) add(key, "Invalid uuid")
    }

    fun maxLength(
        key: String,
        value: String?,
        max: Int,
    ) {
        if (value != null && value.length > max) add(key, "String must contain at most $max character(s)")
    }

    fun identity(
        id: String?,
        version: Int?,
    ) {
        optionalUuid("id", id)
        if (version != null && version < 0) add("version", "Number must be greater than or equal to 0")
    }

    fun editPair(
        id: String?,
        version: Int?,
    ) {
        if ((id == null) != (version == null)) add("version", EDIT_NEEDS_VERSION)
    }
}

private fun isRealDate(value: String): Boolean {
    val (year, month, day) =
        listOf(
            value.substring(0, 4),
            value.substring(5, 7),
            value.substring(8, 10),
        ).map { it.toInt() }
    val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    val days = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
    return month in 1..12 && day in 1..days[month - 1]
}

/** Validates a symptom entry against [today], the device's own calendar day. Empty means valid. */
fun validateSymptomEntry(
    entry: SymptomEntryPayload,
    today: String,
): Map<String, String> {
    val errors = Errors()
    errors.identity(entry.id, entry.version)
    entry.occurredOn?.let {
        errors.date("occurredOn", it)
        if (it <= today) Unit else errors.add("occurredOn", "Date must not be in the future")
    } ?: errors.required("occurredOn")
    entry.bodyRegion?.let { errors.region("bodyRegion", it) } ?: errors.required("bodyRegion")
    entry.severity?.let {
        if (it < 0) errors.add("severity", "Number must be greater than or equal to 0")
        if (it > 10) errors.add("severity", "Number must be less than or equal to 10")
    } ?: errors.required("severity")
    errors.maxLength("description", entry.description, 2000)
    errors.optionalUuid("relatedSessionId", entry.relatedSessionId)
    errors.optionalUuid("relatedExerciseId", entry.relatedExerciseId)
    errors.maxLength("customExerciseName", entry.customExerciseName, 120)
    errors.optionalUuid("issueId", entry.issueId)
    if (!errors.aborted) {
        if (entry.relatedExerciseId != null && entry.customExerciseName != null) {
            errors.add("customExerciseName", "Choose an exercise or enter its name")
        }
        errors.editPair(entry.id, entry.version)
    }
    return errors.map
}

/** Validates a symptom issue. Empty means valid. */
fun validateSymptomIssue(issue: SymptomIssuePayload): Map<String, String> {
    val errors = Errors()
    errors.identity(issue.id, issue.version)
    issue.title?.let {
        errors.maxLength("title", it, 80)
        if (jsTrim(it).isEmpty()) errors.add("title", "A title is required")
    } ?: errors.required("title")
    issue.bodyRegion?.let { errors.region("bodyRegion", it) }
    issue.openedOn?.let { errors.date("openedOn", it) } ?: errors.required("openedOn")
    issue.resolvedOn?.let { errors.date("resolvedOn", it) }
    if (!errors.aborted) {
        if (issue.resolvedOn != null && issue.openedOn != null && issue.resolvedOn < issue.openedOn) {
            errors.add("resolvedOn", "Resolution cannot precede opening")
        }
        errors.editPair(issue.id, issue.version)
    }
    return errors.map
}
