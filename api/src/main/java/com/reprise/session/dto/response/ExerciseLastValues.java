package com.reprise.session.dto.response;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What one exercise looked like the last time it was trained, as a reference point for planning the
 * next session.
 *
 * <p>{@code sets} is a faithful read of every live set of that exercise in that session,
 * <b>warm-ups included</b>. A caller showing "what I did last time" should see what it did last
 * time; the eligibility rule that excludes warm-ups governs {@code topSet} and the from-routine
 * prefill, not this list.
 *
 * <p><b>{@code setIndex} may repeat within {@code sets}.</b> When one session names an exercise
 * twice, both entries' sets are reported as that exercise's history, and each entry numbers its own
 * sets from zero. The list order is authoritative; {@code setIndex} is the stored per-entry number
 * and is not a key over this list. Of the arrays this aggregate returns that carry an index at all,
 * this is the only one whose index repeats: {@code SessionExerciseResponse.orderIndex} and {@code
 * ExerciseSetResponse.setIndex} are both renumbered densely per parent by {@code DenseOrder}, and
 * {@code LastValuesResponse.items} carries no index to repeat. Scoped to this aggregate
 * deliberately — the wider claim, that no other array in the whole API repeats its index, is not
 * one any test here checks.
 *
 * <p>{@code topSet} is one of the elements of {@code sets}, not a separate computation over
 * different data — the heaviest by the stored {@code weightKg} among non-warm-up sets. It is {@code
 * null} when no eligible set carries a weight, which is every cardio and hold exercise.
 */
public record ExerciseLastValues(
    UUID exerciseId,
    UUID sessionId,
    LocalDate performedOn,
    ExerciseSetResponse topSet,
    List<ExerciseSetResponse> sets) {}
