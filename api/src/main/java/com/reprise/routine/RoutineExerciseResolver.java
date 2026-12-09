package com.reprise.routine;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.common.util.DenseOrder;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exercise.ExerciseKind;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.routine.dto.request.RoutineExerciseFields;

import lombok.RequiredArgsConstructor;

/**
 * The rules a routine's exercise list must satisfy before it is written, and the defaults it is
 * given: exercise visibility, the catalogue's bodyweight and kind seeds, and dense ordering, all in
 * the same class. The first three consult the catalogue, each once for the whole list.
 *
 * <p>Separate from {@code RoutineService} because the rules need unit tests that do not go through
 * a routine write. This class is the routine's own: it is package-private, and every method takes
 * {@link RoutineExerciseFields}, a routine DTO, so nothing here is reachable from outside this
 * package. What sub-project 2b reuses is shared through public ports instead — the visibility rule
 * through {@link ExerciseVisibility}, the dense-ordering rule through {@link DenseOrder}.
 */
@Component
@RequiredArgsConstructor
class RoutineExerciseResolver {

  private final ExerciseVisibility exerciseVisibility;

  /**
   * Refuses an entry naming an exercise the caller cannot see. {@code
   * fk_routine_exercises_exercise} permits any row in {@code exercises}, and the routine being
   * written is legitimately the caller's, so no ownership check on the routine catches it.
   *
   * <p><b>The harm is not that the caller reads the other user's exercise name back.</b> It cannot:
   * {@code RoutineExerciseResponse} carries {@code exerciseId} and the caller's own {@code
   * customName}, {@link RoutineExercise} has no association to an {@code Exercise}, and the
   * generated mapper resolves no name — the response echoes what was sent. An earlier version of
   * this javadoc said otherwise, which is worse than saying nothing: the next reader checks it,
   * finds no name in any response, and concludes the check is redundant. Two things are real.
   *
   * <p><b>An existence oracle.</b> Without the check the two outcomes differ — a genuine exercise
   * id belonging to anyone is accepted, while a fabricated one reaches the foreign key and is
   * refused as a conflict. That is enough to ask whether an arbitrary id names a real row, and it
   * is the disclosure the catalogue answers a 404 rather than a 403 to deny.
   *
   * <p><b>A cross-user reference nothing can clean up.</b> The stored row holds a foreign key into
   * another user's private data, and {@code fk_routine_exercises_exercise} declares no {@code ON
   * DELETE} action, so that exercise cannot be removed while a stranger's routine points at it.
   * Deletion here is deliberately auditable rather than cascading, so the reference outlives every
   * route its owner has.
   *
   * <p>The rule is the catalogue's own, in {@code ExerciseCatalogService.require}: the row exists,
   * is not tombstoned, and is either global or the caller's. Two visibility rules that disagree
   * would be worse than either alone, so this asks the catalogue rather than restating it.
   *
   * <p>A 400 rather than a 404: the routine being written exists and the fault is in the payload.
   * The message names the array index, because a client sending twenty entries cannot otherwise
   * tell which one was refused.
   *
   * <p>One query for the whole list, and one refusal for every index it condemns. The ids are
   * collected first and asked about together; a lookup per entry would be twenty round trips for a
   * routine with twenty exercises, and throwing at the first bad index would make the client pay
   * those round trips at the other end instead — the answer already names every one of them. {@link
   * FieldViolationException} is an {@link InvalidRequestException}, so the status is unchanged and
   * a single violation reads exactly as it did before.
   */
  void requireVisible(UUID userId, List<RoutineExerciseFields> entries) {
    Set<UUID> referenced = new LinkedHashSet<>();
    for (RoutineExerciseFields entry : entries) {
      if (entry.exerciseId() != null) {
        referenced.add(entry.exerciseId());
      }
    }
    if (referenced.isEmpty()) {
      return;
    }
    Set<UUID> visible = exerciseVisibility.visibleIds(userId, referenced);
    List<FieldViolation> violations = new ArrayList<>();
    for (int i = 0; i < entries.size(); i++) {
      UUID exerciseId = entries.get(i).exerciseId();
      if (exerciseId != null && !visible.contains(exerciseId)) {
        violations.add(
            new FieldViolation(
                "exercises[" + i + "].exerciseId", "does not name an exercise you can use"));
      }
    }
    if (!violations.isEmpty()) {
      throw new FieldViolationException(violations);
    }
  }

  /**
   * The routine's exercise list with {@code bodyweight} defaulted from the catalogue: an entry that
   * omits the flag takes {@code true} when the exercise it names is a bodyweight movement, and
   * {@code false} otherwise. An entry that states the flag is returned untouched.
   *
   * <p><b>{@code != null}, not {@code Boolean.TRUE.equals}.</b> The seed is a default, not an
   * override: a client that has decided this pull-up is done on an assisted machine sends {@code
   * false}, and only a null test can tell that from a field the client never filled in. It is what
   * makes the flag overridable at all.
   *
   * <p>An entry naming no catalogue exercise — {@code customName} alone — seeds {@code false}:
   * there is no row to read {@code equipment} from, and BR-01 already guarantees it names one or
   * the other.
   *
   * <p>One query for the whole list, and only for the ids that actually need it. Here rather than
   * in {@link RoutineExerciseReconciler}, where the row is built, for the reason {@link
   * #requireVisible} is here: the catalogue is reachable only through {@link ExerciseVisibility},
   * and a lookup at the point each row is constructed would be a lookup per entry — twenty round
   * trips for a routine with twenty exercises, which is the cost that interface's whole-list shape
   * exists to avoid.
   */
  List<RoutineExerciseFields> withSeededBodyweight(
      UUID userId, List<RoutineExerciseFields> entries) {
    Set<UUID> unseeded = new LinkedHashSet<>();
    for (RoutineExerciseFields entry : entries) {
      if (entry.bodyweight() == null && entry.exerciseId() != null) {
        unseeded.add(entry.exerciseId());
      }
    }
    Set<UUID> bodyweight =
        unseeded.isEmpty() ? Set.of() : exerciseVisibility.bodyweightIds(userId, unseeded);
    List<RoutineExerciseFields> seeded = new ArrayList<>(entries.size());
    for (RoutineExerciseFields entry : entries) {
      seeded.add(
          entry.bodyweight() != null
              ? entry
              : entry.withBodyweight(
                  entry.exerciseId() != null && bodyweight.contains(entry.exerciseId())));
    }
    return List.copyOf(seeded);
  }

  /** Seeds absent entry kinds from visible exercises for REST and future MCP callers. */
  List<RoutineExerciseFields> withSeededKind(UUID userId, List<RoutineExerciseFields> entries) {
    Set<UUID> unseeded = new LinkedHashSet<>();
    for (RoutineExerciseFields entry : entries) {
      if (entry.kind() == null && entry.exerciseId() != null) {
        unseeded.add(entry.exerciseId());
      }
    }
    Map<UUID, ExerciseKind> kinds =
        unseeded.isEmpty() ? Map.of() : exerciseVisibility.defaultKinds(userId, unseeded);
    List<RoutineExerciseFields> seeded = new ArrayList<>(entries.size());
    for (RoutineExerciseFields entry : entries) {
      ExerciseKind kind =
          entry.kind() == null && entry.exerciseId() != null ? kinds.get(entry.exerciseId()) : null;
      seeded.add(kind == null ? entry : entry.withKind(RoutineExerciseKind.valueOf(kind.name())));
    }
    return List.copyOf(seeded);
  }

  /**
   * The routine's exercise list, in the stored order: densely numbered from zero. The rule itself —
   * the three subtleties around a missing index, a missing id and the {@code short} counter — lives
   * in {@link DenseOrder} now; this method only supplies the routine's own accessors.
   */
  List<RoutineExerciseFields> inDenseOrder(List<RoutineExerciseFields> entries) {
    return DenseOrder.apply(
        entries,
        RoutineExerciseFields::orderIndex,
        RoutineExerciseFields::id,
        RoutineExerciseFields::withOrderIndex);
  }
}
