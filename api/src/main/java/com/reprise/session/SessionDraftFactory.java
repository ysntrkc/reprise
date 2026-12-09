package com.reprise.session;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.reprise.common.util.UuidV7;
import com.reprise.routine.RoutineExerciseKind;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseLastValues;
import com.reprise.session.dto.response.ExerciseSetResponse;

/**
 * A routine plus what its exercises weighed last time, composed into the session a user is about to
 * perform — the whole of F-06's "populate the routine template with last-used values".
 *
 * <p><b>The routine decides how many sets; the history decides what is in them.</b> Count, in order
 * of precedence: {@code targetSets} when the routine states one, else the eligible count from
 * history, else one. Set <i>i</i> takes {@code weightKg}, {@code reps}, {@code perSide} and {@code
 * restSeconds} from eligible set <i>i</i>; past the end of that list — the routine asks for four
 * sets and you did three — the surplus repeats the last eligible set.
 *
 * <p><b>Where the routine states a target, the target wins.</b> {@code targetReps} becomes {@code
 * reps} when it parses as a positive {@code Short} and {@code repsLabel} otherwise, with the other
 * of the pair left null — {@code target_reps} is a {@code varchar(20)} holding strings like {@code
 * "8-12"}. {@code targetRestSeconds} becomes {@code restSeconds}. The routine is the plan; the
 * history is only how the plan went last time.
 *
 * <p>Every composed set is {@code WORKING} and {@code completed: false}. They are planned sets, not
 * performed ones, and marking them completed would record work nobody has done.
 */
final class SessionDraftFactory {

  private SessionDraftFactory() {}

  static CreateSessionRequest compose(
      RoutineDetailResponse routine,
      Map<UUID, ExerciseLastValues> history,
      UUID sessionId,
      LocalDate performedOn,
      UUID placeId,
      String note) {
    List<SessionExerciseFields> exercises =
        routine.exercises().stream().map(entry -> composeExercise(entry, history)).toList();
    return new CreateSessionRequest(
        sessionId, performedOn, placeId, null, null, null, null, null, note, null, null, exercises);
  }

  /**
   * <b>The session records what it asked for, not only what was done.</b> The routine's targets are
   * copied onto the session at composition and never read back from the routine afterwards: a
   * routine edited next week must not change what last week's session was judged against, which is
   * the whole reason {@code session_exercises} carries {@code target_*} columns of its own.
   *
   * <p>{@code targetReps} goes through {@link #parsePositiveShort} — {@code
   * routine_exercises.target_reps} is a {@code varchar(20)} and {@code
   * session_exercises.target_reps } a {@code smallint}, so {@code "8-12"} resolves to no target at
   * all. That is the same rule {@link #repsFieldsFrom} applies to the set's own {@code reps}/{@code
   * repsLabel} pair, called rather than restated: a second, more generous reading here — {@code
   * "8-12"} as its lower bound — would put two answers for one input in one class, and they would
   * drift the first time either was touched. <b>A null target is unjudgeable, never missed</b>:
   * nothing may read the absence of a prescription as a failed one.
   *
   * <p>{@code targetWeightKg} is the routine's starting weight for STRENGTH when the exercise has
   * no eligible history, else null; the PWA's F-21 prescription has no server counterpart (spec
   * §5). The PWA prescribes it from the user's history before offline composition (F-21); this
   * endpoint retains last-values composition. The routine's {@code targetDurationSeconds} carries
   * into the session with its other prescription fields.
   *
   * <p>{@code supersetGroup} and {@code bodyweight} carry straight over, mirroring {@code
   * RoutineDraftFactory#composeExercise} in the opposite direction: a session drafted from a paired
   * routine that lost its pairings would be data loss on a route the product advertises.
   *
   * <p>The routine entry's {@code note} carries over as the session exercise's {@code note}, so a
   * cue written in the routine is in front of the user while they log. The session's copy can then
   * be edited without touching the routine.
   */
  private static SessionExerciseFields composeExercise(
      RoutineExerciseResponse entry, Map<UUID, ExerciseLastValues> history) {
    List<ExerciseSetResponse> eligible = eligibleSets(entry, history);
    BigDecimal starting =
        entry.kind() == RoutineExerciseKind.STRENGTH && eligible.isEmpty()
            ? entry.targetWeightKg()
            : null;
    return new SessionExerciseFields(
        UuidV7.generate(),
        entry.exerciseId(),
        entry.customName(),
        entry.orderIndex(),
        SessionExerciseKind.valueOf(entry.kind().name()),
        entry.supersetGroup(),
        entry.bodyweight(),
        entry.targetSets(),
        parsePositiveShort(entry.targetReps()),
        entry.targetSetReps(),
        starting,
        entry.targetDurationSeconds(),
        entry.targetRestSeconds(),
        entry.note(),
        composeSets(entry, eligible, starting));
  }

  /**
   * An entry naming only a custom name performs no lookup at all — there is no {@code exerciseId}
   * to look up with, not a lookup that comes back empty.
   */
  private static List<ExerciseSetResponse> eligibleSets(
      RoutineExerciseResponse entry, Map<UUID, ExerciseLastValues> history) {
    if (entry.exerciseId() == null) {
      return List.of();
    }
    ExerciseLastValues lastValues = history.get(entry.exerciseId());
    if (lastValues == null) {
      return List.of();
    }
    return lastValues.sets().stream().filter(set -> set.setType().countsTowardTargets()).toList();
  }

  private static List<ExerciseSetFields> composeSets(
      RoutineExerciseResponse entry, List<ExerciseSetResponse> eligible, BigDecimal starting) {
    int count = setCount(entry, eligible);
    List<ExerciseSetFields> sets = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      sets.add(composeSet(entry, sourceFor(eligible, index), (short) index, starting));
    }
    return List.copyOf(sets);
  }

  /**
   * Clamped to {@link ExerciseSetFields#MAX_SETS_PER_EXERCISE} — the same constant {@code
   * RoutineExerciseFields.targetSets} carries as its own {@code @Max} bound. That annotation is the
   * primary gate, refusing such a routine at the boundary that accepts it; this clamp is the second
   * enforcement point, for a routine row written before the annotation existed, which still reaches
   * this call unguarded — {@code SessionFromRoutineDrafter} validates what this composes, but only
   * after it has run. Without it, a stored {@code targetSets} above the max composed a session this
   * endpoint could create but {@code PUT /workout-sessions/{id}} could never replace, since {@code
   * SessionExerciseFields.sets} refuses more than the identical constant.
   *
   * <p>Clamped at the bottom for the same reason and by the same argument: {@code
   * chk_routine_exercises_target_sets} (V25) was added {@code NOT VALID} and stays unvalidated on a
   * database whose old rows violated it, so a row written before {@code @PositiveOrZero} existed
   * can still hold a negative, and it reaches {@code new ArrayList<>(count)} below as {@code
   * IllegalArgumentException: Illegal Capacity} — a 500 on this route rather than a session. Zero,
   * not one, because {@code @PositiveOrZero} admits zero: the clamp lands on the nearest count the
   * boundary itself would have accepted, inventing no set the routine never asked for. The composed
   * {@code targetSets} keeps the stored negative, so the drafter's validation refuses it rather
   * than this clamp hiding it.
   */
  private static int setCount(RoutineExerciseResponse entry, List<ExerciseSetResponse> eligible) {
    if (entry.targetSets() != null) {
      return Math.clamp(entry.targetSets(), 0, ExerciseSetFields.MAX_SETS_PER_EXERCISE);
    }
    return eligible.isEmpty() ? 1 : eligible.size();
  }

  /** Past the end of the eligible list, the surplus repeats the last eligible set. */
  private static ExerciseSetResponse sourceFor(List<ExerciseSetResponse> eligible, int index) {
    if (eligible.isEmpty()) {
      return null;
    }
    return eligible.get(Math.min(index, eligible.size() - 1));
  }

  private static ExerciseSetFields composeSet(
      RoutineExerciseResponse entry, ExerciseSetResponse source, short index, BigDecimal starting) {
    RepsFields reps = repsFieldsFrom(entry, source, index);
    return new ExerciseSetFields(
        UuidV7.generate(),
        index,
        SetType.WORKING,
        reps.reps(),
        reps.repsLabel(),
        source == null ? startingWeightFor(entry, index, starting) : source.weightKg(),
        source == null ? null : source.perSide(),
        null,
        null,
        null,
        null,
        null,
        restSecondsFrom(entry, source),
        false,
        null);
  }

  /**
   * {@code targetReps} wins when the routine states one: numeric becomes {@code reps}, anything
   * else becomes {@code repsLabel}. Absent, {@code reps} falls back to the source set and {@code
   * repsLabel} stays null — history never supplies a label.
   */
  private static RepsFields repsFieldsFrom(
      RoutineExerciseResponse entry, ExerciseSetResponse source, int index) {
    String targetReps =
        entry.targetSetReps() == null ? entry.targetReps() : entry.targetSetReps().get(index);
    if (targetReps == null) {
      return new RepsFields(source == null ? null : source.reps(), null);
    }
    Short parsed = parsePositiveShort(targetReps);
    return parsed != null ? new RepsFields(parsed, null) : new RepsFields(null, targetReps);
  }

  private static BigDecimal startingWeightFor(
      RoutineExerciseResponse entry, int index, BigDecimal uniform) {
    if (entry.kind() != RoutineExerciseKind.STRENGTH) return null;
    return entry.targetSetWeightsKg() == null ? uniform : entry.targetSetWeightsKg().get(index);
  }

  private static Short restSecondsFrom(RoutineExerciseResponse entry, ExerciseSetResponse source) {
    if (entry.targetRestSeconds() != null) {
      return entry.targetRestSeconds();
    }
    return source == null ? null : source.restSeconds();
  }

  /** {@code null} for anything that is not a strictly positive {@code Short} — including "8-12". */
  private static Short parsePositiveShort(String value) {
    try {
      short parsed = Short.parseShort(value);
      return parsed > 0 ? parsed : null;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private record RepsFields(Short reps, String repsLabel) {}
}
