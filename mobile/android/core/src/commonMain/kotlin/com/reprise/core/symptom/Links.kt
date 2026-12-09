package com.reprise.core.symptom

import com.reprise.core.api.model.SymptomEntryPayload

/** The three things a symptom entry can point at; the field each one clears is `removeSymptomLink`'s map. */
enum class SymptomLink(
    val key: String,
) {
    SESSION("session"),
    EXERCISE("exercise"),
    ISSUE("issue"),
    ;

    companion object {
        fun fromKey(key: String): SymptomLink = entries.first { it.key == key }
    }
}

fun SymptomEntryPayload.withoutLink(link: SymptomLink): SymptomEntryPayload =
    when (link) {
        SymptomLink.SESSION -> copy(relatedSessionId = null)
        SymptomLink.EXERCISE -> copy(relatedExerciseId = null)
        SymptomLink.ISSUE -> copy(issueId = null)
    }
