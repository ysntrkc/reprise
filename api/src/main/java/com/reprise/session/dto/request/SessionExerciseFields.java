package com.reprise.session.dto.request;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.reprise.session.SessionExerciseKind;

/**
 * One entry of a session's exercise list as the client sends it.
 *
 * <p>{@code id} may be client-assigned: an entry created offline keeps the identity the device gave
 * it. {@code exerciseId} names a catalogue or own exercise and {@code customName} names one that is
 * not in the catalogue at all; BR-01 requires at least one of the two, and both together are legal
 * — a reference with an overridden display name.
 *
 * <p>{@code orderIndex} expresses relative order only. The server sorts by it and renumbers
 * densely, so the value stored is not necessarily the value sent.
 *
 * <p>{@code customName} carries a {@code @Size(max = 160)} bound, matching {@code varchar(160)} on
 * {@code session_exercises} (V4__create_sessions.sql:36). Without it an over-long value reaches the
 * column and fails there — measured in sub-project 2a, before sub-project 12a, as a 409 {@code
 * DUPLICATE_RESOURCE} ("The request conflicts with existing data"). Now Postgres's {@code 22001}
 * becomes Hibernate's {@code DataException}, Spring translates that to {@code
 * DataIntegrityViolationException}, and the global advice returns a 500 {@code INTERNAL_ERROR}:
 * only a unique violation is a 409. A wrong status for the wrong reason is why the bound exists.
 * {@code note} is deliberately left unbounded — it maps to {@code text}, which has no length to
 * exceed.
 *
 * <p>{@code sets} carries {@code @Valid} of its own, not only {@code @Size} on this class's own
 * fields — the second level of Task 13's cascade. {@code CreateSessionRequest.exercises} and {@code
 * ReplaceSessionRequest.exercises} cascade {@code @Valid} into each {@code SessionExerciseFields};
 * without the identical annotation here, that cascade stops at this level and never reaches {@link
 * ExerciseSetFields}'s own bounds, exactly as {@code WorkoutSessionControllerTest}'s nested {@code
 * repsLabel} test measures directly.
 *
 * <p>{@code sets} also carries {@code @Size(max = ExerciseSetFields.MAX_SETS_PER_EXERCISE)} — the
 * sibling of this class's own {@link #MAX_EXERCISES_PER_SESSION} bound, wired the same way {@code
 * MAX_EXERCISES_PER_SESSION} is on {@code CreateSessionRequest.exercises} and {@code
 * ReplaceSessionRequest.exercises}. Left unwired, a payload could name an unbounded number of sets
 * on one exercise, which at {@link com.reprise.common.util.DenseOrder}'s {@code short} counter
 * wraps past 32767 into a 500 rather than a 400 — the gap {@code WorkoutSessionControllerTest} now
 * proves closed alongside the nested {@code repsLabel} test.
 *
 * <p>{@code targetSets}, {@code targetReps}, {@code targetDurationSeconds} and {@code
 * targetRestSeconds} carry {@code @PositiveOrZero}: zero and null stay legal, a negative is a 400
 * naming the field ({@code MALFORMED} on {@code POST /sync/push}). {@code targetWeightKg} stays
 * signed, an assisted load being negative. The annotation is the primary gate and {@code
 * V25__add_non_negative_checks.sql}'s {@code chk_session_exercises_target_*} constraints are the
 * second layer: a {@code CHECK} alone would surface the same value as a 500 or {@code
 * APPLY_FAILED}, not a refusal naming the field.
 *
 * <p>{@code targetWeightKg} carries {@code @Digits(integer = 4, fraction = 2)} matching {@code
 * numeric(6,2)}. As with the set and effort values in {@link ExerciseSetFields}, an over-precise
 * value is refused before PostgreSQL can round it while the response echoes the input. The target
 * stays signed; the integer bound is column capacity, not a plausibility rule.
 */
public record SessionExerciseFields(
    UUID id,
    UUID exerciseId,
    @Size(max = 160) String customName,
    Short orderIndex,
    SessionExerciseKind kind,
    UUID supersetGroup,
    Boolean bodyweight,
    @PositiveOrZero Short targetSets,
    @PositiveOrZero Short targetReps,
    @Size(min = 1, max = 100) List<@NotBlank @Size(max = 20) String> targetSetReps,
    @Digits(integer = 4, fraction = 2) BigDecimal targetWeightKg,
    @PositiveOrZero Integer targetDurationSeconds,
    @PositiveOrZero Short targetRestSeconds,
    String note,
    @Valid @Size(max = ExerciseSetFields.MAX_SETS_PER_EXERCISE) List<ExerciseSetFields> sets) {

  /**
   * How many of these one session may carry. Declared on the element rather than on one request,
   * because every write that replaces the list needs the same bound and a second number is how the
   * two come to disagree.
   */
  public static final int MAX_EXERCISES_PER_SESSION = 200;

  /**
   * A copy with {@code bodyweight} replaced, for the catalogue seed {@code SessionExerciseResolver}
   * applies to an entry that omits the flag — the sibling of {@link #withOrderIndex} below, and
   * spelled the same way for the same reason: a record has no {@code with} by default. The routine
   * aggregate's {@code RoutineExerciseFields#withBodyweight} is the twin of this one, and exists
   * because the same seed runs on both write paths.
   */
  public SessionExerciseFields withBodyweight(Boolean newBodyweight) {
    return new SessionExerciseFields(
        id,
        exerciseId,
        customName,
        orderIndex,
        kind,
        supersetGroup,
        newBodyweight,
        targetSets,
        targetReps,
        targetSetReps,
        targetWeightKg,
        targetDurationSeconds,
        targetRestSeconds,
        note,
        sets);
  }

  /** A copy with {@code kind} replaced for a missing entry-kind seed. */
  public SessionExerciseFields withKind(SessionExerciseKind newKind) {
    return new SessionExerciseFields(
        id,
        exerciseId,
        customName,
        orderIndex,
        newKind,
        supersetGroup,
        bodyweight,
        targetSets,
        targetReps,
        targetSetReps,
        targetWeightKg,
        targetDurationSeconds,
        targetRestSeconds,
        note,
        sets);
  }

  /** A copy with {@code orderIndex} replaced — a record has no {@code with} by default. */
  public SessionExerciseFields withOrderIndex(Short newOrderIndex) {
    return new SessionExerciseFields(
        id,
        exerciseId,
        customName,
        newOrderIndex,
        kind,
        supersetGroup,
        bodyweight,
        targetSets,
        targetReps,
        targetSetReps,
        targetWeightKg,
        targetDurationSeconds,
        targetRestSeconds,
        note,
        sets);
  }
}
