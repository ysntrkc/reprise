package com.reprise.routine;

import java.util.UUID;

import com.reprise.routine.dto.response.RoutineDetailResponse;

/**
 * One owner's routine, for a feature package that needs to read one. Nothing else crosses this
 * boundary out of {@code com.reprise.routine}.
 *
 * <p>A port rather than a widened {@code RoutineRepository}, for the reason {@link
 * com.reprise.exercise.ExerciseVisibility} is one: that repository stays package-private, so no
 * other feature can reach past the ownership rule into the aggregate's rows. {@code
 * com.reprise.session} is the intended first caller; Task 8 adds it. Today the only callers are
 * this package's adapter and its test.
 *
 * <p>Returns {@code RoutineDetailResponse} rather than a narrower projection. That record is
 * already public and already carries every field a draft reads — {@code targetSets}, {@code
 * targetReps}, {@code targetRestSeconds}, {@code targetDurationSeconds}, {@code kind}, {@code
 * exerciseId}, {@code customName}, {@code orderIndex}, {@code note}. A second type carrying a
 * subset of an existing one is a second thing to keep in step with the first.
 */
public interface RoutineTemplate {

  /**
   * The caller's own routine, with the exercises it still has, in stored order.
   *
   * @throws com.reprise.exception.ResourceNotFoundException when the routine is absent, tombstoned
   *     or another user's — one answer for all three, so a stranger's routine cannot be told apart
   *     from one that never existed.
   */
  RoutineDetailResponse forOwner(UUID userId, UUID routineId);
}
