package com.reprise.core.progression

/*
 * Did the last session hit its target? Port of `web/src/features/progression/verdict.ts`.
 */

/** LINEAR and DOUBLE judge reps against `targetReps`; TIME judges seconds against `targetDurationSeconds`. */
fun judge(
    rule: Rule,
    entry: HistoryEntry,
): Verdict {
    val time = rule == Rule.TIME
    val target = (if (time) entry.targetDurationSeconds else entry.targetReps) ?: return Verdict.Unjudged
    val sets = entry.countedSets
    if (sets.isEmpty()) return Verdict.Miss(MissCause.ZeroSets)
    val uncompleted = sets.indexOfFirst { !it.completed }
    if (uncompleted >= 0) return Verdict.Miss(MissCause.Uncompleted(uncompleted + 1))
    if (entry.targetSets != null &&
        sets.size < entry.targetSets
    ) {
        return Verdict.Miss(MissCause.ShortSets(sets.size, entry.targetSets))
    }
    val below =
        sets.indexOfFirst { set ->
            (if (time) set.durationSeconds else set.reps).let { it == null || it < target }
        }
    if (below < 0) return Verdict.Hit
    val set = sets[below]
    val cause =
        if (time) {
            MissCause.DurationBelow(
                below + 1,
                set.durationSeconds,
                target,
            )
        } else {
            MissCause.RepsBelow(below + 1, set.reps, target)
        }
    return Verdict.Miss(cause)
}

/** Each set against its own target, set by set. */
fun judgePyramid(entry: HistoryEntry): Verdict {
    val target = entry.targetSetReps ?: return Verdict.Unjudged
    val sets = entry.countedSets
    if (sets.isEmpty()) return Verdict.Miss(MissCause.ZeroSets)
    val uncompleted = sets.take(target.size).indexOfFirst { !it.completed }
    if (uncompleted >= 0) return Verdict.Miss(MissCause.Uncompleted(uncompleted + 1))
    if (sets.size < target.size) return Verdict.Miss(MissCause.ShortSets(sets.size, target.size))
    val below =
        target.indices.indexOfFirst {
            sets.getOrNull(it)?.reps.let { actual ->
                actual == null ||
                    actual < target[it]
            }
        }
    if (below < 0) return Verdict.Hit
    return Verdict.Miss(MissCause.RepsBelow(below + 1, sets[below].reps, target[below]))
}
