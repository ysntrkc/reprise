package com.reprise.session.dto.request;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.reprise.session.SetType;

/**
 * One set of one session exercise, as the client sends it.
 *
 * <p>{@code id} may be client-assigned: a set recorded offline keeps the identity the device gave
 * it. {@code setIndex} expresses relative order only — the server sorts by it and renumbers
 * densely, so the value stored is not necessarily the value sent.
 *
 * <p>{@code repsLabel} carries a {@code @Size(max = 20)} bound and {@code note} a {@code @Size(max
 * = 255)} bound, matching {@code varchar(20)} and {@code varchar(255)} on {@code exercise_sets}
 * (V4__create_sessions.sql:60, 69). Without them an over-long value reaches the column and fails
 * there — measured in sub-project 2a, before sub-project 12a, as a 409 {@code DUPLICATE_RESOURCE}
 * ("The request conflicts with existing data"). Now Postgres's {@code 22001} becomes Hibernate's
 * {@code DataException}, Spring translates that to {@code DataIntegrityViolationException}, and the
 * global advice returns a 500 {@code INTERNAL_ERROR}: only a unique violation is a 409. A wrong
 * status for the wrong reason is why the bounds exist.
 *
 * <p>Both bounds are enforced at {@code WorkoutSessionController}, whose {@code create} and {@code
 * replace} methods bind their bodies with {@code @Valid @RequestBody}. Reaching a set means
 * cascading twice — {@code CreateSessionRequest.exercises}/{@code ReplaceSessionRequest.exercises}
 * carry {@code @Valid}, and so does {@code SessionExerciseFields.sets} — so an over-long value here
 * is a 400 rather than reaching the column, exactly as {@code WorkoutSessionControllerTest}'s
 * nested {@code repsLabel} test proves.
 *
 * <p>{@code POST /sync/push} is the second body that binds these records, and it does not reach
 * them through {@code @Valid @RequestBody}: the payload travels as a {@code JsonNode}, so {@code
 * SessionSyncHandler.bind} runs the validator itself over the same cascade. The refusal there is a
 * {@code MALFORMED} conflict rather than a 400 — one mutation is refused, not the batch — and the
 * value still never reaches the column. Until sub-project 3's review it did.
 *
 * <p>{@code rpe} carries {@code chk_sets_rpe}'s own 6–10 floor and {@code rir} carries {@code
 * chk_sets_rir}'s own 0–10 range, both as {@code @DecimalMin}/{@code @DecimalMax}, and the class
 * itself carries {@link SingleEffortScale}, {@code chk_sets_effort_scale}'s "at most one of
 * rir/rpe" read as a class-level constraint rather than a bound either field could carry alone. All
 * three reach the same two routes {@code repsLabel} and {@code note} do, for the identical reason:
 * a value {@code chk_sets_rpe}, {@code chk_sets_rir} or {@code chk_sets_effort_scale} would
 * otherwise refuse reaches Postgres as a 500 {@code INTERNAL_ERROR}, not the 400 naming the field
 * that these give instead. {@code rir}'s bound arrived one branch later than {@code rpe}'s and
 * matters more on {@code POST /sync/push}: there an unbounded {@code rir} reached the CHECK inside
 * the {@code REQUIRES_NEW} commit and {@code SyncService.outcomeFor}'s catch-all reported {@code
 * APPLY_FAILED}, the reason the sync design treats as transient, so the client's outbox retried
 * forever a mutation no retry could fix.
 *
 * <p>Both also carry {@code @Digits(integer = 2, fraction = 1)}, matching {@code numeric(3,1)} on
 * both columns. Without it an in-range but over-precise value — {@code 7.55} — passes validation
 * and Postgres rounds it to {@code 7.6} on the way in, while the {@code 201} body is built from the
 * managed entity and echoes the {@code 7.55} the client sent. A response disagreeing with the next
 * {@code GET} is worse than a refusal, so the refusal is what the client gets.
 *
 * <p>{@code reps}, {@code durationSeconds}, {@code distanceKm}, {@code rpm} and {@code restSeconds}
 * carry {@code @PositiveOrZero}: zero and null stay legal (an unfilled or instantaneous set), a
 * negative is a 400 naming the field. {@code weightKg} stays signed, because an assisted movement
 * is logged as a negative load. As with {@code rir} and {@code rpe}, the annotation is the primary
 * gate and the database is the second layer: {@code V25__add_non_negative_checks.sql} adds {@code
 * chk_sets_reps}, {@code chk_sets_duration}, {@code chk_sets_distance}, {@code chk_sets_rpm} and
 * {@code chk_sets_rest}. A {@code CHECK} alone would let the value reach Postgres and come back as
 * a 500 {@code INTERNAL_ERROR} on the REST routes and as {@code APPLY_FAILED} on {@code POST
 * /sync/push}, the transient-looking reason whose outbox retries forever a mutation no retry can
 * fix. Those five were added {@code NOT VALID} and validated only where no old row violated them,
 * so on a database holding one, that {@code CHECK} still refuses any later write to the old row
 * until it is corrected in the same write.
 *
 * <p>{@code weightKg} carries {@code @Digits(integer = 4, fraction = 2)} matching {@code
 * numeric(6,2)}, and {@code distanceKm} carries {@code @Digits(integer = 3, fraction = 3)} matching
 * {@code numeric(6,3)}. As for {@code rir} and {@code rpe}, an over-precise value is refused before
 * PostgreSQL can round it while the response echoes the input. Weight stays signed; distance keeps
 * its non-negative floor. The integer bounds are column capacity, not a plausibility rule.
 */
@SingleEffortScale
public record ExerciseSetFields(
    UUID id,
    Short setIndex,
    SetType setType,
    @PositiveOrZero Short reps,
    @Size(max = 20) String repsLabel,
    @Digits(integer = 4, fraction = 2) BigDecimal weightKg,
    Boolean perSide,
    @PositiveOrZero Integer durationSeconds,
    @PositiveOrZero @Digits(integer = 3, fraction = 3) BigDecimal distanceKm,
    @PositiveOrZero Short rpm,
    @DecimalMin(value = "0") @DecimalMax(value = "10") @Digits(integer = 2, fraction = 1)
        BigDecimal rir,
    @DecimalMin(value = "6") @DecimalMax(value = "10") @Digits(integer = 2, fraction = 1)
        BigDecimal rpe,
    @PositiveOrZero Short restSeconds,
    Boolean completed,
    @Size(max = 255) String note) {

  /**
   * How many of these one session exercise may carry. Declared on the element rather than on one
   * request, because every write that replaces the list needs the same bound and a second number is
   * how the two come to disagree.
   *
   * <p>Wired as {@code @Size(max = MAX_SETS_PER_EXERCISE)} on {@code SessionExerciseFields.sets} —
   * the same way {@code SessionExerciseFields.MAX_EXERCISES_PER_SESSION} is applied on both {@code
   * CreateSessionRequest.exercises} and {@code ReplaceSessionRequest.exercises}.
   */
  public static final int MAX_SETS_PER_EXERCISE = 100;

  /** A copy with {@code setIndex} replaced — a record has no {@code with} by default. */
  public ExerciseSetFields withSetIndex(Short newSetIndex) {
    return new ExerciseSetFields(
        id,
        newSetIndex,
        setType,
        reps,
        repsLabel,
        weightKg,
        perSide,
        durationSeconds,
        distanceKm,
        rpm,
        rir,
        rpe,
        restSeconds,
        completed,
        note);
  }
}
