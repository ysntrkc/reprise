package com.reprise.core.equipment

/*
 * Which rack entry serves an exercise, and the hardware's names. Port of
 * `web/src/features/equipment/kinds.ts`.
 */

/**
 * Catalogue equipment to the rack kinds that could serve it. 'cable', 'machine' and 'body only' are
 * absent on purpose: no rack kind serves them, so an exercise using one consults no ladder at all.
 */
private val RACK_KINDS: Map<String, List<String>> =
    mapOf(
        "barbell" to listOf("BARBELL"),
        "e-z curl bar" to listOf("BARBELL"),
        "dumbbell" to listOf("LOADABLE_DUMBBELL", "FIXED_DUMBBELL"),
    )

/**
 * `null` is "no opinion": the equipment is absent, as for a custom exercise with no catalogue row, and
 * [selectEntry] falls back to the single-entry rule. Equipment no rack kind serves returns an empty
 * list instead: the rack's opinion is "nothing here serves it".
 */
fun rackKindsFor(equipment: String?): List<String>? = equipment?.let { RACK_KINDS[it.lowercase()].orEmpty() }

/**
 * The one entry that serves this exercise, or null. Ambiguity always resolves to null: consulting the
 * wrong ladder is worse than consulting none. [unread] holds the kinds of entries this client cannot
 * read ([unreadKinds]); they still count.
 */
fun selectEntry(
    entries: List<RackEntry>,
    equipment: String?,
    unread: List<String> = emptyList(),
): RackEntry? {
    val kinds = rackKindsFor(equipment) ?: return entries.singleOrNull()?.takeIf { unread.isEmpty() }
    if (unread.any { it in kinds }) return null
    return entries.filter { it.kind in kinds }.singleOrNull()
}

private val KIND_NAMES =
    mapOf("BARBELL" to "Barbell", "LOADABLE_DUMBBELL" to "Loadable dumbbells", "FIXED_DUMBBELL" to "Fixed dumbbells")

/** Hardware names for display; unknown server-valid kinds remain readable. */
fun kindName(kind: String): String =
    KIND_NAMES[kind]
        ?: kind.lowercase().split('_').joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }

/** Two entries of one kind, named for the same-kind notices: "barbells", "sets of loadable dumbbells". */
fun pairName(kind: String): String =
    when {
        kind == "BARBELL" -> "barbells"
        kind.endsWith("DUMBBELL") -> "sets of ${kindName(kind).lowercase()}"
        else -> "${kindName(kind).lowercase()} entries"
    }

/** Unknown kinds keep their stored count at the caller. */
fun implementCountFor(kind: String): Int? =
    when (kind) {
        "BARBELL" -> 1
        "LOADABLE_DUMBBELL", "FIXED_DUMBBELL" -> 2
        else -> null
    }

/**
 * The kind that makes selection ambiguous (two or more entries of one kind this exercise could use,
 * counting unreadable ones), or null: "two barbells here" rather than "no rack described".
 */
fun ambiguousKind(
    entries: List<RackEntry>,
    equipment: String?,
    unread: List<String> = emptyList(),
): String? {
    val kinds = rackKindsFor(equipment) ?: return null
    val all = entries.map { it.kind } + unread
    return kinds.firstOrNull { kind -> all.count { it == kind } > 1 }
}
