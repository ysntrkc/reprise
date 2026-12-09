package com.reprise.routine.dto.request;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.reprise.routine.RoutineExerciseKind;
import com.reprise.session.dto.request.ExerciseSetFields;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One entry of a routine's exercise list as the client sends it.
 *
 * <p>{@code id} may be client-assigned: an entry created offline keeps the identity the device gave
 * it. {@code exerciseId} names a catalogue or own exercise and {@code customName} names one that is
 * not in the catalogue at all; BR-01 requires at least one of the two, and both together are legal
 * — a reference with an overridden display name.
 *
 * <p>{@code orderIndex} expresses relative order only. The server sorts by it and renumbers
 * densely, so the value stored is not necessarily the value sent.
 *
 * <p>{@code customName} and {@code targetReps} carry {@code @Size} bounds matching {@code
 * varchar(160)} and {@code varchar(20)} on {@code routine_exercises} (V3__create_routines.sql:24,
 * 28). Without them an over-long value reached the column and failed there — before sub-project
 * 12a, measured as a 409 {@code DUPLICATE_RESOURCE} ("The request conflicts with existing data").
 * Now Postgres's {@code 22001} becomes Hibernate's {@code DataException}, Spring translates that to
 * {@code DataIntegrityViolationException}, and {@code GlobalExceptionHandler} returns a 500 {@code
 * INTERNAL_ERROR}: only a unique violation is a 409. The old 409 was a wrong status for the wrong
 * reason, worse than a 500; the 500 is honest but still not the 400 naming the field that these
 * bounds give. {@code name} on the routine itself carries the equivalent bound and would fail
 * identically; {@code description} and {@code note} do not, and are deliberately left unbounded —
 * both map to {@code text} columns with no length to exceed. These bounds are only enforced where
 * {@code exercises} is bound with {@code @Valid @RequestBody} <em>and</em> the field itself carries
 * {@code @Valid} so validation cascades into each element's own constraints — see {@link
 * CreateRoutineRequest#exercises()} and {@link ReplaceRoutineRequest#exercises()}. That cascade is
 * not what enforces {@link #MAX_PER_ROUTINE} below, which needs no cascade at all — see its own
 * javadoc.
 *
 * <p>{@code targetSets} and {@code targetRestSeconds} carry {@code @PositiveOrZero}, and {@code
 * V25__add_non_negative_checks.sql} adds {@code chk_routine_exercises_target_sets} and {@code
 * chk_routine_exercises_target_rest} as the second layer. The annotation is the primary gate: a
 * {@code CHECK} alone would turn the same value into a 500 on the REST routes and {@code
 * APPLY_FAILED} on {@code POST /sync/push}, not the 400 or {@code MALFORMED} naming the field. On
 * the from-routine draft path {@code SessionDraftFactory} feeds {@code targetSets} straight into
 * {@code new ArrayList<>(count)} — a negative value reaching that call unguarded throws {@code
 * IllegalArgumentException: Illegal Capacity}, a 500 on a route this record never touches, which is
 * why the value is refused at the boundary that accepted it in the first place. The {@code CHECK}
 * was added {@code NOT VALID} and validated only where no old row violated it, so a row written
 * before it existed can still hold a negative on a database where it stayed unvalidated.
 *
 * <p>{@code targetSets} also carries {@code @Max(ExerciseSetFields.MAX_SETS_PER_EXERCISE)}: without
 * an upper bound, {@code SessionDraftFactory} composed exactly {@code targetSets} sets with no cap
 * of its own, so a routine with {@code targetSets: 500} drafted a session with 500 sets — one the
 * API could create but could never replace, since {@code SessionExerciseFields.sets} refuses more
 * than {@link ExerciseSetFields#MAX_SETS_PER_EXERCISE} with the identical {@code @Size} bound.
 * Citing that constant here, rather than restating the number, is what keeps the two from silently
 * drifting apart. This bound stops such a routine from being written at all; {@code
 * SessionDraftFactory}'s own clamp to the same constant is the second enforcement point, for a
 * routine written before this annotation existed.
 *
 * <p>{@code targetWeightKg} is an optional starting weight in kg: used only when the exercise has
 * no history (spec D1), never shared (D6), and backed by the V28 CHECK constraint as a second
 * layer.
 *
 * <p>Each per-set column replaces its scalar independently. A present array is STRENGTH-only and
 * has exactly {@code targetSets} elements (1–100); weight elements may be null. The effective entry
 * list is checked after catalogue kind seeding, before any row is changed.
 */
public record RoutineExerciseFields(
    UUID id,
    UUID exerciseId,
    @Size(max = 160) String customName,
    Short orderIndex,
    RoutineExerciseKind kind,
    UUID supersetGroup,
    Boolean bodyweight,
    @PositiveOrZero @Max(ExerciseSetFields.MAX_SETS_PER_EXERCISE) Short targetSets,
    @Size(max = 20) String targetReps,
    @PositiveOrZero Short targetRestSeconds,
    @Positive Integer targetDurationSeconds,
    @DecimalMin("0") @Digits(integer = 4, fraction = 2) BigDecimal targetWeightKg,
    List<String> targetSetReps,
    @ArraySchema(schema = @Schema(types = {"number", "null"})) List<BigDecimal> targetSetWeightsKg,
    String note) {

  /**
   * How many of these one routine may carry. Declared on the element rather than on one request,
   * because every write that replaces the list needs the same bound and a second number is how the
   * two come to disagree.
   *
   * <p>Two reasons for a bound at all. {@code order_index} is {@code smallint} and the dense
   * renumbering counts in a {@code short}: at 32768 entries that counter wraps to −32768 and the
   * next {@code List.get} throws — measured at that exact size, {@code
   * ArrayIndexOutOfBoundsException: Index -32768 out of bounds for length 32768}, where 32767
   * entries complete normally. That is a 500, not the silently negative {@code order_index} it
   * looks like it should be: a wrong order is not the risk, an unhandled crash is. And nothing else
   * bounds the payload — the visibility check resolves every id in one {@code IN} and the insert
   * batches the lot, however many arrive.
   *
   * <p><b>Enforced at {@code RoutineController}</b>, where {@code create} and {@code replace} bind
   * their bodies with {@code @Valid @RequestBody}. That alone is what checks this bound:
   * {@code @Size} on a collection field reads its size directly and needs no cascade to do it —
   * measured by stripping {@code @Valid} from {@code CreateRoutineRequest.exercises} alone and
   * confirming {@code CreateRoutineRequestTest}'s 201-entry test still turns the payload away;
   * {@code ReplaceRoutineRequest.exercises} carries the identical two annotations and is not
   * separately measured, on the strength of that being the same mechanism. The field's
   * {@code @Valid} is what {@code customName} and {@code targetReps} need instead, to validate each
   * element; it plays no part in this bound. {@code RoutineService} deliberately does not re-check
   * it — two copies of a number are how they come to disagree — so a payload over this size never
   * reaches {@code inDenseOrder} at all; it is refused at the boundary with a 400 naming {@code
   * exercises} before a repository is touched.
   *
   * <p>200 rather than either extreme. A training template is tens of entries — a long circuit is
   * perhaps 40 — so 200 is out of reach of any honest client and refuses nothing real, while
   * sitting two orders of magnitude below the point where the {@code short} counter matters. It is
   * a payload bound, not a domain rule: nothing about a routine says 200 is meaningful.
   */
  public static final int MAX_PER_ROUTINE = 200;

  /**
   * A copy with {@code bodyweight} replaced, for the catalogue seed {@code RoutineExerciseResolver}
   * applies to an entry that omits the flag — the sibling of {@link #withOrderIndex} below, and
   * spelled the same way for the same reason: a record has no {@code with} by default.
   */
  public RoutineExerciseFields withBodyweight(Boolean newBodyweight) {
    return new RoutineExerciseFields(
        id,
        exerciseId,
        customName,
        orderIndex,
        kind,
        supersetGroup,
        newBodyweight,
        targetSets,
        targetReps,
        targetRestSeconds,
        targetDurationSeconds,
        targetWeightKg,
        targetSetReps,
        targetSetWeightsKg,
        note);
  }

  /** A copy with {@code kind} replaced for a missing entry-kind seed. */
  public RoutineExerciseFields withKind(RoutineExerciseKind newKind) {
    return new RoutineExerciseFields(
        id,
        exerciseId,
        customName,
        orderIndex,
        newKind,
        supersetGroup,
        bodyweight,
        targetSets,
        targetReps,
        targetRestSeconds,
        targetDurationSeconds,
        targetWeightKg,
        targetSetReps,
        targetSetWeightsKg,
        note);
  }

  /** A copy with {@code orderIndex} replaced — a record has no {@code with} by default. */
  public RoutineExerciseFields withOrderIndex(Short newOrderIndex) {
    return new RoutineExerciseFields(
        id,
        exerciseId,
        customName,
        newOrderIndex,
        kind,
        supersetGroup,
        bodyweight,
        targetSets,
        targetReps,
        targetRestSeconds,
        targetDurationSeconds,
        targetWeightKg,
        targetSetReps,
        targetSetWeightsKg,
        note);
  }
}
