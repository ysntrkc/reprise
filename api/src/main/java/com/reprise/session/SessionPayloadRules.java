package com.reprise.session;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;

/**
 * Shape rules for a session-exercise payload, checked before any of it is reconciled against
 * storage. Every method here is a pure function over the request DTO tree — no repository, no
 * persisted row reaches this class — and two of them read across both child levels of that tree at
 * once: an exercise's own id, and the set ids nested beneath every exercise in the list, together.
 * {@link SessionExerciseReconciler}'s own instance methods work the other way, each against one
 * level, against what is stored.
 */
final class SessionPayloadRules {

  private static final String EXERCISES = "exercises[";

  private SessionPayloadRules() {}

  /**
   * BR-01: an entry names a catalogue exercise, or names one in free text, or both. {@code
   * chk_session_exercises_identity} says the same thing at the table, but a constraint reached is a
   * 500 {@code INTERNAL_ERROR} for something the client could have been told about with a 400
   * naming the field — the same wrong-status-for-the-wrong-reason {@link ExerciseSetFields}
   * documents for its own bounds. Every offending index is named, not just the first.
   */
  static void requireIdentified(List<SessionExerciseFields> entries) {
    List<FieldViolation> violations = new ArrayList<>();
    for (int i = 0; i < entries.size(); i++) {
      SessionExerciseFields entry = entries.get(i);
      if (entry.exerciseId() == null && entry.customName() == null) {
        violations.add(
            new FieldViolation(EXERCISES + i + "]", "must carry exerciseId or customName"));
      }
    }
    if (!violations.isEmpty()) {
      throw new FieldViolationException(violations);
    }
  }

  /** A frozen per-set rep plan belongs only to a strength entry. */
  static void requireTargetSetRepsOnStrength(List<SessionExerciseFields> entries) {
    List<FieldViolation> violations = new ArrayList<>();
    for (int i = 0; i < entries.size(); i++) {
      SessionExerciseFields entry = entries.get(i);
      if (entry.targetSetReps() != null
          && entry.kind() != null
          && entry.kind() != SessionExerciseKind.STRENGTH) {
        violations.add(
            new FieldViolation(
                EXERCISES + i + "].targetSetReps", "is allowed only for STRENGTH entries"));
      }
    }
    if (!violations.isEmpty()) {
      throw new FieldViolationException(violations);
    }
  }

  /**
   * Refuses a payload that repeats a child id — an exercise id repeated among {@code entries}, or a
   * set id repeated anywhere beneath them, including a set id that appears under two different
   * exercises. A per-exercise check could not catch the second case: {@link
   * ExerciseSetReconciler#reconcile} only ever sees one exercise's own set list, so a set id
   * repeated across two different exercises would be invisible to a check scoped that way. This
   * method closes the gap with one {@code seenSetIds} shared across the whole payload rather than
   * reset per exercise, so a repeat is caught wherever its two occurrences fall — {@link
   * ExerciseSetReconciler} itself runs no distinct-id check of its own; this is the only one on the
   * write path.
   *
   * <p>A set id that appears only <b>once</b>, under a different exercise than it is currently
   * stored under, is not a repeat but a legitimate move; nothing here refuses it, and {@code
   * SessionExerciseReconciler#resolveMovedSets} re-points the stored row before either exercise's
   * own set reconciliation runs.
   *
   * <p>Left unchecked, the second {@link ExerciseSetReconciler#reconcile} call to see a repeated
   * set id finds no entry for it in the map slice filed under the exercise it now names and takes
   * the insert path, under an id the first call's row already carries — itself freshly built too,
   * when neither occurrence was ever stored. {@code persist()} finds that id already registered in
   * the session's identity map and throws {@code NonUniqueObjectException} there, before either
   * instance issues any SQL; Spring translates it to {@code DuplicateKeyException}, a {@code
   * DataIntegrityViolationException} subclass (verified against the class itself), which {@code
   * GlobalExceptionHandler}'s handler now maps to <b>500 {@code INTERNAL_ERROR}</b>: no SQLState
   * 23505 identifies a unique violation — a wrong status for a wrong reason, where a 400 naming the
   * field is correct.
   *
   * <p>An entry or set with no id is skipped; two of those mint separate ids and cannot collide.
   * The repeat is named, not the first occurrence — the first is legitimate.
   */
  static void requireDistinctIds(List<SessionExerciseFields> entries) {
    Set<UUID> seenExerciseIds = new HashSet<>(Math.max(16, entries.size() * 2));
    Set<UUID> seenSetIds = new HashSet<>();
    List<FieldViolation> violations = new ArrayList<>();
    for (int i = 0; i < entries.size(); i++) {
      SessionExerciseFields entry = entries.get(i);
      UUID id = entry.id();
      if (id != null && !seenExerciseIds.add(id)) {
        violations.add(
            new FieldViolation(EXERCISES + i + "].id", "repeats an id used earlier in the list"));
      }
      collectSetViolations(i, setsOf(entry), seenSetIds, violations);
    }
    if (!violations.isEmpty()) {
      throw new FieldViolationException(violations);
    }
  }

  /**
   * The set-id half of {@link #requireDistinctIds}, walking one exercise's set list against {@code
   * seenSetIds} — shared across the whole call, not reset per exercise, which is what catches a
   * repeat across two exercises instead of two independently-clean lists.
   */
  private static void collectSetViolations(
      int exerciseIndex,
      List<ExerciseSetFields> sets,
      Set<UUID> seenSetIds,
      List<FieldViolation> violations) {
    for (int j = 0; j < sets.size(); j++) {
      UUID setId = sets.get(j).id();
      if (setId != null && !seenSetIds.add(setId)) {
        violations.add(
            new FieldViolation(
                EXERCISES + exerciseIndex + "].sets[" + j + "].id",
                "repeats a set id used earlier in the payload"));
      }
    }
  }

  /** {@code entry.sets()}, never {@code null} — a payload that omits the list carries no sets. */
  private static List<ExerciseSetFields> setsOf(SessionExerciseFields entry) {
    return entry.sets() == null ? List.of() : entry.sets();
  }
}
