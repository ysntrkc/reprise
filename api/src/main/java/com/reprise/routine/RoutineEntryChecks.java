package com.reprise.routine;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.session.dto.request.ExerciseSetFields;

/**
 * The entry rules a routine create runs before anything is written, shared by the real write and a
 * dry run so a preview answers exactly what the confirm would.
 *
 * <p>Static for the reason {@link RoutineFieldWriter}'s methods are: the write paths' own unit
 * tests run the real checks rather than a mock that enforces nothing.
 */
final class RoutineEntryChecks {

  private RoutineEntryChecks() {}

  /**
   * Checks run in a fixed order. BR-01 first, because an entry that identifies no exercise is
   * malformed and refusing it costs nothing — running the visibility query first would spend a
   * round trip resolving ids for a payload already known to be bad. Distinct ids second, before
   * anything is built: two entries in one create payload sharing an id both mint the same primary
   * key, and without this check the second insert's {@code persist()} collides with the identity
   * the first already claims in the session — thrown as {@code NonUniqueObjectException} before
   * either reaches the database, not at a flush — a {@code DataIntegrityViolationException} by the
   * time it reaches {@code GlobalExceptionHandler}, and now a 500 {@code INTERNAL_ERROR}: no
   * SQLState 23505 identifies a unique violation, and nothing pre-existing conflicted; one payload
   * just repeated itself. {@link RoutineExerciseReconciler#requireDistinctIds} is the same guard
   * {@code replace} runs, run here for the identical reason: both take the same {@code exercises}
   * array with client-supplied ids, and the offline outbox that resends one is exactly the
   * population this aggregate exists to serve. Visibility third, and it is the step this write path
   * exists to apply: {@code fk_routine_exercises_exercise} accepts any row in {@code exercises}, so
   * without it a caller could plant a stranger's private exercise id in their own routine — {@link
   * RoutineExerciseResolver#requireVisible} carries what that costs, and it is not the name. The
   * bodyweight and kind seeds run next; per-set validation precedes dense ordering.
   */
  static List<RoutineExerciseFields> denseChecked(
      RoutineExerciseResolver resolver, UUID userId, List<RoutineExerciseFields> entries) {
    RoutineExerciseReconciler.requireIdentified(entries);
    RoutineExerciseReconciler.requireDistinctIds(entries);
    resolver.requireVisible(userId, entries);
    List<RoutineExerciseFields> seeded = resolver.withSeededBodyweight(userId, entries);
    seeded = resolver.withSeededKind(userId, seeded);
    requirePerSetTargets(seeded);
    return resolver.inDenseOrder(seeded);
  }

  /** Validate the entire effective list before reconciliation can dirty any managed child. */
  static void requirePerSetTargets(List<RoutineExerciseFields> entries) {
    List<FieldViolation> errors = new ArrayList<>();
    for (int i = 0; i < entries.size(); i++) {
      RoutineExerciseFields entry = entries.get(i);
      String path = "exercises[" + i + "].";
      arrayShape(entry, entry.targetSetReps(), entry.targetReps(), path + "targetSetReps", errors);
      arrayShape(
          entry,
          entry.targetSetWeightsKg(),
          entry.targetWeightKg(),
          path + "targetSetWeightsKg",
          errors);
      repsElements(entry.targetSetReps(), path + "targetSetReps", errors);
      weightElements(entry.targetSetWeightsKg(), path + "targetSetWeightsKg", errors);
    }
    if (!errors.isEmpty()) throw new FieldViolationException(errors);
  }

  private static void arrayShape(
      RoutineExerciseFields entry,
      List<?> values,
      Object scalar,
      String path,
      List<FieldViolation> errors) {
    if (values == null) return;
    if (scalar != null)
      errors.add(new FieldViolation(path, "cannot be combined with its scalar target"));
    if (entry.kind() != null && entry.kind() != RoutineExerciseKind.STRENGTH) {
      errors.add(new FieldViolation(path, "is only allowed for STRENGTH entries"));
    }
    if (entry.targetSets() == null
        || entry.targetSets() < 1
        || entry.targetSets() > ExerciseSetFields.MAX_SETS_PER_EXERCISE
        || values.size() != entry.targetSets()) {
      errors.add(
          new FieldViolation(path, "must match targetSets, which must be between 1 and 100"));
    }
  }

  private static void repsElements(List<String> values, String path, List<FieldViolation> errors) {
    if (values == null) return;
    for (int i = 0; i < values.size(); i++) {
      String value = values.get(i);
      if (value == null || value.isBlank() || value.length() > 20) {
        errors.add(
            new FieldViolation(
                path + "[" + i + "]", "must be non-blank and at most 20 characters"));
      }
    }
  }

  private static void weightElements(
      List<BigDecimal> values, String path, List<FieldViolation> errors) {
    if (values == null) return;
    for (int i = 0; i < values.size(); i++) {
      BigDecimal value = values.get(i);
      if (value != null
          && (value.signum() < 0
              || value.compareTo(new BigDecimal("9999.99")) > 0
              || value.scale() > 2)) {
        errors.add(
            new FieldViolation(
                path + "[" + i + "]",
                "must be null or 0–9999.99 kg with at most two decimal places"));
      }
    }
  }
}
