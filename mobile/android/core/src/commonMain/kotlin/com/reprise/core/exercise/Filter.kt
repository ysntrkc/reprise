package com.reprise.core.exercise

import kotlinx.serialization.Serializable

/*
 * The picker's search: filter by `GET /exercises`' own parameters, then rank a typed query. Port of
 * `web/src/features/exercise/filter.ts`. Names sort by [names], the screen's collator: ICU's root
 * collation, which is what the web's `localeCompare` uses.
 */

/** One value per facet, as `GET /exercises` takes them. A null criterion is "not filtering on this". */
@Serializable
data class ExerciseCriteria(
    /** Case-insensitive match over the name; blank matches everything. */
    val q: String = "",
    val equipment: String? = null,
    /** Matched against the primary muscles only, as the API documents. */
    val muscle: String? = null,
    val category: String? = null,
    val level: String? = null,
    val ownedOnly: Boolean = false,
)

// JavaScript's `\s`, which `trim` and the token split use.
private const val JS_SPACE = "\uFEFF\t\n\u000B\u000C\r                  　"
private val TOKENS = Regex("[$JS_SPACE]+")

internal fun jsTrim(text: String) = text.trim { it in JS_SPACE }

private val NUMBERS = setOf(CharCategory.DECIMAL_DIGIT_NUMBER, CharCategory.LETTER_NUMBER, CharCategory.OTHER_NUMBER)

private fun isWordCharacter(c: Char) = c.isLetter() || c.category in NUMBERS

/** True when [needle] occurs in [name] at its start or right after a character that is not a letter or number. */
private fun startsAWord(
    name: String,
    needle: String,
): Boolean {
    var at = name.indexOf(needle)
    while (at >= 0) {
        if (at == 0 || !isWordCharacter(name[at - 1])) return true
        at = name.indexOf(needle, at + 1)
    }
    return false
}

/** 0 exact, 1 name prefix, 2 word start, 3 substring, 4 every word of the needle somewhere, -1 no match. */
private fun matchTier(
    name: String,
    needle: String,
): Int {
    val lower = name.lowercase()
    return when {
        lower == needle -> 0
        lower.startsWith(needle) -> 1
        startsAWord(lower, needle) -> 2
        lower.contains(needle) -> 3
        needle.split(TOKENS).all { lower.contains(it) } -> 4
        else -> -1
    }
}

private data class Score(
    val group: Int,
    val uses: Int,
    val tier: Int,
)

/**
 * A typed search's order: an exact name first, then matches the user has logged (most used first,
 * ties by tier, shorter name, A–Z), then never-used matches by tier, shorter name, A–Z. A blank
 * query is browsing and keeps the caller's order. [usage] is sessions per exercise id.
 */
fun rankExercises(
    list: List<CatalogueExercise>,
    q: String,
    usage: Map<String, Int>,
    names: Comparator<String>,
): List<CatalogueExercise> {
    val needle = jsTrim(q).lowercase()
    if (needle.isEmpty()) return list
    val scores =
        list.associate { exercise ->
            val tier = matchTier(exercise.name, needle)
            val uses = if (tier < 0) 0 else maxOf(0, usage[exercise.id] ?: 0)
            // Exact first, non-matches last; logged before never-used falls out of the uses order.
            val group =
                if (tier == 0) {
                    0
                } else if (tier < 0) {
                    2
                } else {
                    1
                }
            exercise.id to Score(group, uses, tier)
        }
    return list.sortedWith(
        compareBy<CatalogueExercise> { scores.getValue(it.id).group }
            .thenByDescending { scores.getValue(it.id).uses }
            .thenBy { scores.getValue(it.id).tier }
            .thenBy { it.name.length }
            .thenBy(names) { it.name },
    )
}

/** Every criterion must hold; the result is in name order. */
fun filterExercises(
    exercises: List<CatalogueExercise>,
    criteria: ExerciseCriteria,
    names: Comparator<String>,
): List<CatalogueExercise> {
    val needle = jsTrim(criteria.q).lowercase()
    return exercises
        .filter { exercise ->
            (needle.isEmpty() || matchTier(exercise.name, needle) >= 0) &&
                (criteria.equipment == null || exercise.equipment == criteria.equipment) &&
                (criteria.category == null || exercise.category == criteria.category) &&
                (criteria.level == null || exercise.level == criteria.level) &&
                (criteria.muscle == null || criteria.muscle in exercise.primaryMuscles) &&
                (!criteria.ownedOnly || exercise.ownerId != null)
        }.sortedWith(compareBy(names) { it.name })
}
