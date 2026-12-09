package com.reprise.routine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.DraftRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.session.SessionExerciseKind;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * A logged session turned back into a reusable routine — the mirror of {@link
 * com.reprise.session.SessionDraftFactory}, and the route sub-project 2a deferred.
 *
 * <p>Targets are derived over the sets whose {@link
 * com.reprise.session.SetType#countsTowardTargets} is true — the same predicate the last-values top
 * set and the from-routine prefill apply, reached from this package because it lives on the public
 * enum rather than in either aggregate. {@code targetSets} is their count.
 *
 * <p>For {@link SessionExerciseKind#STRENGTH} entries, each eligible set contributes an element:
 * its numeric {@code reps} as text, or its {@code repsLabel} when {@code reps} is null. If every
 * eligible set has an element and all elements agree, {@code targetReps} is that common value and
 * {@code targetSetReps} is null. If all elements are present and they differ, {@code targetSetReps}
 * carries the elements in set order and {@code targetReps} is null. If any eligible set has neither
 * numeric reps nor a label, derivation falls back to the legacy range or modal label rule. Every
 * element fits {@code target_set_reps}' {@code varchar(20)}: a {@code smallint} renders in at most
 * six characters, and a label is read from {@code exercise_sets.reps_label}, itself {@code
 * varchar(20)}.
 *
 * <p>Non-STRENGTH entries ({@link SessionExerciseKind#CARDIO} and {@link SessionExerciseKind#HOLD})
 * keep the legacy rule unchanged: {@code targetReps} is their common {@code reps} as a string when
 * they agree and {@code "{min}-{max}"} when they do not, falling back to the most frequent {@code
 * repsLabel} when no eligible set carries numeric {@code reps}.
 *
 * <p>{@code targetRestSeconds} is the most frequent non-null {@code restSeconds}. Both modes break
 * ties by first occurrence in set order, so the result is deterministic rather than dependent on
 * map iteration — each is computed over a {@link LinkedHashMap} keyed by the value itself, so the
 * first distinct value encountered is also the first considered when counts tie.
 *
 * <p>Weights are dropped, because {@code routine_exercises} has no weight column on this path.
 *
 * <p>The PWA mirrors this in {@code web/src/features/routine/fromSession.ts}, because it composes
 * offline. {@code RoutineDraftFactoryContractTest} and its Vitest twin read one shared fixture
 * ({@code contract/routine-from-session.json}), so the two cannot drift silently.
 */
final class RoutineDraftFactory {

  private static final int MAX_NAME_LENGTH = 120;

  private RoutineDraftFactory() {}

  static CreateRoutineRequest compose(
      WorkoutSessionResponse session, DraftRoutineRequest request, UUID routineId) {
    List<RoutineExerciseFields> exercises =
        session.exercises().stream().map(RoutineDraftFactory::composeExercise).toList();
    return new CreateRoutineRequest(
        routineId,
        nameFor(request, session),
        request.description(),
        session.placeId(),
        null,
        exercises);
  }

  /**
   * The body's name wins when present; otherwise the session's own note stands in, trimmed and
   * truncated to the column width; otherwise the performed date. A caller that sent {@code name}
   * meant to name it, so a blank one is refused by {@link DraftRoutineRequest}'s own validation
   * rather than falling through here.
   */
  private static String nameFor(DraftRoutineRequest request, WorkoutSessionResponse session) {
    if (request.name() != null) {
      return request.name();
    }
    String note = session.note();
    if (note != null && !note.isBlank()) {
      String trimmed = note.strip();
      return trimmed.length() > MAX_NAME_LENGTH ? trimmed.substring(0, MAX_NAME_LENGTH) : trimmed;
    }
    return "Session of " + session.performedOn();
  }

  /**
   * {@code supersetGroup} and {@code bodyweight} carry straight over from the session's own entry —
   * session to routine, so the session's own {@link SessionExerciseResponse} is the read side,
   * unlike {@link com.reprise.session.SessionFromRoutineDrafter}'s opposite direction. A routine
   * drafted from a session that silently lost its pairings and its bodyweight flags would be data
   * loss on a route the product already advertises.
   */
  private static RoutineExerciseFields composeExercise(SessionExerciseResponse entry) {
    List<ExerciseSetResponse> eligible =
        entry.sets().stream().filter(set -> set.setType().countsTowardTargets()).toList();
    RepsTargets repsTargets = repsTargetsFrom(entry.kind(), eligible);
    return new RoutineExerciseFields(
        null,
        entry.exerciseId(),
        entry.customName(),
        entry.orderIndex(),
        RoutineExerciseKind.valueOf(entry.kind().name()),
        entry.supersetGroup(),
        entry.bodyweight(),
        targetSetsFrom(eligible),
        repsTargets.targetReps(),
        modal(eligible.stream().map(ExerciseSetResponse::restSeconds).toList()),
        null,
        null, // a routine drafted from a session already has history behind it (spec §5)
        repsTargets.targetSetReps(),
        null,
        entry.note());
  }

  private static Short targetSetsFrom(List<ExerciseSetResponse> eligible) {
    return eligible.isEmpty() ? null : (short) eligible.size();
  }

  private record RepsTargets(String targetReps, List<String> targetSetReps) {}

  private static RepsTargets repsTargetsFrom(
      SessionExerciseKind kind, List<ExerciseSetResponse> eligible) {
    if (eligible.isEmpty()) {
      return new RepsTargets(null, null);
    }
    if (kind == SessionExerciseKind.STRENGTH) {
      List<String> elements = new ArrayList<>(eligible.size());
      for (ExerciseSetResponse set : eligible) {
        if (set.reps() != null) {
          elements.add(String.valueOf(set.reps()));
        } else if (set.repsLabel() != null && !set.repsLabel().isBlank()) {
          elements.add(set.repsLabel());
        } else {
          return new RepsTargets(legacyTargetRepsFrom(eligible), null);
        }
      }
      boolean allEqual = elements.stream().allMatch(e -> e.equals(elements.get(0)));
      if (allEqual) {
        return new RepsTargets(elements.get(0), null);
      }
      return new RepsTargets(null, elements);
    }
    return new RepsTargets(legacyTargetRepsFrom(eligible), null);
  }

  private static String legacyTargetRepsFrom(List<ExerciseSetResponse> eligible) {
    List<Short> reps =
        eligible.stream().map(ExerciseSetResponse::reps).filter(Objects::nonNull).toList();
    if (!reps.isEmpty()) {
      return rangeOrCommon(reps);
    }
    return modal(eligible.stream().map(ExerciseSetResponse::repsLabel).toList());
  }

  private static String rangeOrCommon(List<Short> reps) {
    short min = reps.get(0);
    short max = reps.get(0);
    for (short value : reps) {
      min = (short) Math.min(min, value);
      max = (short) Math.max(max, value);
    }
    return min == max ? String.valueOf(min) : min + "-" + max;
  }

  /**
   * The most frequent non-null value, ties broken by first occurrence in {@code values}' own order.
   * A plain {@code Map} would leave the winner among equal counts to iteration order, which is not
   * set order for a hashed key — the {@link LinkedHashMap} here is what keeps the two the same.
   */
  private static <T> T modal(List<T> values) {
    Map<T, Integer> counts = new LinkedHashMap<>();
    for (T value : values) {
      if (value != null) {
        counts.merge(value, 1, Integer::sum);
      }
    }
    T winner = null;
    int best = 0;
    for (Map.Entry<T, Integer> entry : counts.entrySet()) {
      if (entry.getValue() > best) {
        best = entry.getValue();
        winner = entry.getKey();
      }
    }
    return winner;
  }
}
