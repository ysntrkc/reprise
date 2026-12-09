package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.reprise.common.util.UuidV7;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.DraftRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.session.SessionExerciseKind;
import com.reprise.session.SessionStatus;
import com.reprise.session.SetType;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * One test per row of the target-derivation table in the Task 10 brief, plus a twentieth for {@code
 * orderIndex} propagation — the same unguarded-correct-line class already caught twice on this
 * branch (Task 7's prefill, the from-routine dry-run preview). Fixed constants stand in for "now"
 * throughout — {@link com.reprise.AmbientClockGuardTest} forbids reading the system clock from test
 * fixtures the same as from production code.
 */
class RoutineDraftFactoryTest {

  private static final LocalDate PERFORMED_ON = LocalDate.of(2026, 8, 9);
  private static final Instant UPDATED_AT = Instant.parse("2026-08-01T00:00:00Z");
  private static final UUID ROUTINE_ID = UuidV7.generate();
  private static final UUID PLACE_ID = UuidV7.generate();
  private static final UUID OTHER_PLACE_ID = UuidV7.generate();
  private static final DraftRoutineRequest EMPTY_REQUEST =
      new DraftRoutineRequest(null, null, null);

  private static ValidatorFactory factory;
  private static Validator validator;

  @BeforeAll
  static void startValidator() {
    factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  @AfterAll
  static void stopValidator() {
    factory.close();
  }

  @Test
  void should_useTheSuppliedName_when_theBodyNamesOne() {
    // given: the body names the routine explicitly, and the session also carries a note
    DraftRoutineRequest request = new DraftRoutineRequest(null, "Push Day A", null);
    WorkoutSessionResponse session = session(PLACE_ID, "Felt strong today", List.of());

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, request, ROUTINE_ID);

    // then: the body's name wins over the note
    assertThat(result.name()).isEqualTo("Push Day A");
  }

  @Test
  void should_useTheSessionNote_when_theBodyHasNoName() {
    // given: no name in the body, and a short session note
    WorkoutSessionResponse session = session(PLACE_ID, "Push day A", List.of());

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.name()).isEqualTo("Push day A");
  }

  @Test
  void should_truncateTheNote_when_itExceedsOneHundredAndTwenty() {
    // given: workout_sessions.note is text; routines.name is varchar(120)
    String note = "x".repeat(130);
    WorkoutSessionResponse session = session(PLACE_ID, note, List.of());

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then: the first 120 characters, no ellipsis
    assertThat(result.name()).hasSize(120).isEqualTo("x".repeat(120));
  }

  @Test
  void should_fallBackToTheDate_when_theNoteIsBlank() {
    // given: whitespace-only note — blank means trimmed-empty
    WorkoutSessionResponse session = session(PLACE_ID, "   ", List.of());

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.name()).isEqualTo("Session of 2026-08-09");
  }

  @Test
  void should_fallBackToTheDate_when_thereIsNoNote() {
    // given: no note at all
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of());

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.name()).isEqualTo("Session of 2026-08-09");
  }

  @Test
  void should_acceptANullName_when_theBodyOmitsIt() {
    // given: @NotBlank would reject this null itself — DraftRoutineRequest deliberately does not
    // use it, the same correction PatchRoutineRequest already carries, so a null name is valid
    DraftRoutineRequest request = new DraftRoutineRequest(null, null, "Push day notes");

    // when
    Set<ConstraintViolation<DraftRoutineRequest>> violations = validator.validate(request);

    // then
    assertThat(violations).isEmpty();
  }

  @Test
  void should_countEligibleSets_when_derivingTargetSets() {
    // given: three eligible working sets
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, (short) 10, (short) 90),
            set((short) 1, SetType.WORKING, (short) 10, (short) 90),
            set((short) 2, SetType.WORKING, (short) 10, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetSets()).isEqualTo((short) 3);
  }

  @Test
  void should_excludeWarmUps_when_derivingTargetSets() {
    // given: a 4-set exercise opening with a warm-up gives 3
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WARMUP, (short) 15, (short) 30),
            set((short) 1, SetType.WORKING, (short) 10, (short) 90),
            set((short) 2, SetType.WORKING, (short) 10, (short) 90),
            set((short) 3, SetType.WORKING, (short) 10, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetSets()).isEqualTo((short) 3);
  }

  @Test
  void should_beNull_when_thereAreNoEligibleSets() {
    // given: the only set is a warm-up
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(set((short) 0, SetType.WARMUP, (short) 15, (short) 30));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetSets()).isNull();
  }

  @Test
  void should_useTheCommonRepCount_when_everyEligibleSetAgrees() {
    // given: every eligible set carries the same reps
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, (short) 12, (short) 90),
            set((short) 1, SetType.WORKING, (short) 12, (short) 90),
            set((short) 2, SetType.WORKING, (short) 12, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetReps()).isEqualTo("12");
  }

  @Test
  void should_deriveTargetSetReps_when_repCountsDiffer() {
    // given: eligible reps disagree on STRENGTH entry
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, (short) 8, (short) 90),
            set((short) 1, SetType.WORKING, (short) 10, (short) 90),
            set((short) 2, SetType.WORKING, (short) 12, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then: R9 STRENGTH writes targetSetReps and no targetReps
    assertThat(result.exercises().get(0).targetSetReps()).containsExactly("8", "10", "12");
    assertThat(result.exercises().get(0).targetReps()).isNull();
  }

  @Test
  void should_renderARange_when_repCountsDifferAndAnEligibleSetLacksAnElement() {
    // given: eligible set lacks both reps and label, falling back to range
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, (short) 8, (short) 90),
            set((short) 1, SetType.WORKING, null, (short) 90),
            set((short) 2, SetType.WORKING, (short) 12, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetReps()).isEqualTo("8-12");
    assertThat(result.exercises().get(0).targetSetReps()).isNull();
  }

  @Test
  void should_useTheModalRepsLabel_when_noEligibleSetCarriesNumericRepsAndOneLacksElement() {
    // given: no eligible set carries numeric reps, two distinct labels tie 1-1, and one set has
    // neither,
    // so the old rule applies: first occurrence in set order wins
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, null, "AMRAP", (short) 90),
            set((short) 1, SetType.WORKING, null, "To failure", (short) 90),
            set((short) 2, SetType.WORKING, null, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetReps()).isEqualTo("AMRAP");
    assertThat(result.exercises().get(0).targetSetReps()).isNull();
  }

  @Test
  void should_deriveTargetSetReps_when_noNumericRepsAndDistinctLabels() {
    // given: every eligible set has a label and they differ
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, null, "AMRAP", (short) 90),
            set((short) 1, SetType.WORKING, null, "To failure", (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetSetReps()).containsExactly("AMRAP", "To failure");
    assertThat(result.exercises().get(0).targetReps()).isNull();
  }

  @Test
  void should_deriveTargetSetReps_when_mixingCountsAndLabels() {
    // given: sets with 10, 10, AMRAP
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, (short) 10, (short) 90),
            set((short) 1, SetType.WORKING, (short) 10, (short) 90),
            set((short) 2, SetType.WORKING, null, "AMRAP", (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetSetReps()).containsExactly("10", "10", "AMRAP");
    assertThat(result.exercises().get(0).targetReps()).isNull();
  }

  @Test
  void should_keepRangeRule_when_kindIsHoldAndRepsDiffer() {
    // given: HOLD entry with differing reps
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, (short) 30, (short) 90),
            set((short) 1, SetType.WORKING, (short) 45, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.HOLD, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then: HOLD keeps today's rule unchanged
    assertThat(result.exercises().get(0).targetReps()).isEqualTo("30-45");
    assertThat(result.exercises().get(0).targetSetReps()).isNull();
  }

  @Test
  void should_beNull_when_neitherRepsNorLabelExists() {
    // given: an eligible set with neither a numeric reps nor a label
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets = List.of(set((short) 0, SetType.WORKING, null, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetReps()).isNull();
  }

  @Test
  void should_useTheModalRestSeconds_when_eligibleSetsCarryOne() {
    // given: two eligible sets tie 1-1 on distinct rest seconds — the first occurrence wins
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> sets =
        List.of(
            set((short) 0, SetType.WORKING, (short) 10, (short) 60),
            set((short) 1, SetType.WORKING, (short) 10, (short) 90));
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, sets);
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).targetRestSeconds()).isEqualTo((short) 60);
  }

  @Test
  void should_dropWeights_when_composingARoutine() {
    // given: an eligible set carrying a weight
    UUID exerciseId = UuidV7.generate();
    ExerciseSetResponse weighted =
        new ExerciseSetResponse(
            UuidV7.generate(),
            (short) 0,
            SetType.WORKING,
            (short) 10,
            null,
            new BigDecimal("40.00"),
            false,
            null,
            null,
            null,
            null,
            null,
            (short) 90,
            true,
            null);
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, List.of(weighted));
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then: no weight reaches the routine — RoutineExerciseFields declares no such component at
    // all, so there is nowhere for one to have been dropped into but everywhere
    assertThat(result.exercises()).hasSize(1);
    assertThat(RoutineExerciseFields.class.getRecordComponents())
        .extracting(RecordComponent::getName)
        .noneMatch(name -> name.equals("weightKg") || name.equals("weight"));
  }

  @Test
  void should_keepDuplicateEntriesSeparate_when_theSessionNamesAnExerciseTwice() {
    // given: the same exercise named twice in one session
    UUID exerciseId = UuidV7.generate();
    SessionExerciseResponse first =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, List.of());
    SessionExerciseResponse second =
        exercise(exerciseId, null, (short) 1, SessionExerciseKind.STRENGTH, List.of());
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(first, second));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then: two entries, not merged into one
    assertThat(result.exercises()).hasSize(2);
    assertThat(result.exercises()).allMatch(item -> item.exerciseId().equals(exerciseId));
  }

  @Test
  void should_convertTheKind_when_composing() {
    // given: a session with one cardio exercise
    UUID exerciseId = UuidV7.generate();
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.CARDIO, List.of());
    WorkoutSessionResponse session = session(OTHER_PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(result.exercises().get(0).kind()).isEqualTo(RoutineExerciseKind.CARDIO);
  }

  @Test
  void should_carryThePlaceIdOntoTheDraftedRoutine_when_theSessionHadOne() {
    // given
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of());

    // when
    CreateRoutineRequest draft = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(draft.placeId()).isEqualTo(PLACE_ID);
  }

  @Test
  void should_leaveThePlaceUnset_when_theSessionHadNone() {
    // A session logged with no place must not invent one. This was `RoutinePlace.valueOf` on a
    // null before, guarded by an explicit null check; a UUID passthrough makes the guard
    // unnecessary, and this test is what proves the guard was not load-bearing.
    WorkoutSessionResponse session = session(null, null, List.of());

    // when
    CreateRoutineRequest draft = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then
    assertThat(draft.placeId()).isNull();
  }

  @Test
  void should_produceNoEntries_when_theSessionHasNoExercises() {
    // given
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of());

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then: empty, not an error
    assertThat(result.exercises()).isEmpty();
  }

  @Test
  void should_setOriginRoutineIdToNull_when_theSourceIsASession() {
    // then: CreateRoutineRequest carries no originRoutineId component at all — RoutineFieldWriter's
    // insert never sets one, so a routine created through this path is always born with a null one,
    // exactly as a routine created directly through POST /routines is
    assertThat(CreateRoutineRequest.class.getRecordComponents())
        .extracting(RecordComponent::getName)
        .noneMatch(name -> name.equals("originRoutineId"));
  }

  @Test
  void should_carryTheSessionsOrderOntoEachEntry_when_composing() {
    // given: two entries with distinct, non-zero order
    UUID firstExerciseId = UuidV7.generate();
    UUID secondExerciseId = UuidV7.generate();
    SessionExerciseResponse first =
        exercise(firstExerciseId, null, (short) 5, SessionExerciseKind.STRENGTH, List.of());
    SessionExerciseResponse second =
        exercise(secondExerciseId, null, (short) 2, SessionExerciseKind.STRENGTH, List.of());
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(first, second));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then: each composed entry carries its source exercise's orderIndex
    assertThat(result.exercises().get(0).orderIndex()).isEqualTo((short) 5);
    assertThat(result.exercises().get(1).orderIndex()).isEqualTo((short) 2);
  }

  @Test
  void should_haveNullTargetWeight_when_composingARoutineFromSession() {
    // given: a session with an exercise
    UUID exerciseId = UuidV7.generate();
    SessionExerciseResponse entry =
        exercise(exerciseId, null, (short) 0, SessionExerciseKind.STRENGTH, List.of());
    WorkoutSessionResponse session = session(PLACE_ID, null, List.of(entry));

    // when
    CreateRoutineRequest result = RoutineDraftFactory.compose(session, EMPTY_REQUEST, ROUTINE_ID);

    // then: a routine drafted from a session already has history behind it (spec §5)
    assertThat(result.exercises()).isNotEmpty();
    assertThat(result.exercises()).allMatch(e -> e.targetWeightKg() == null);
  }

  // --- fixtures ---------------------------------------------------------------------------------

  private static WorkoutSessionResponse session(
      UUID placeId, String note, List<SessionExerciseResponse> exercises) {
    return new WorkoutSessionResponse(
        UuidV7.generate(),
        null,
        PERFORMED_ON,
        placeId,
        SessionStatus.COMPLETED,
        null,
        null,
        null,
        null,
        note,
        1,
        UPDATED_AT,
        exercises,
        null);
  }

  private static SessionExerciseResponse exercise(
      UUID exerciseId,
      String customName,
      short orderIndex,
      SessionExerciseKind kind,
      List<ExerciseSetResponse> sets) {
    return new SessionExerciseResponse(
        UuidV7.generate(),
        exerciseId,
        customName,
        orderIndex,
        kind,
        null,
        false,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        sets);
  }

  private static ExerciseSetResponse set(short index, SetType type, Short reps, Short restSeconds) {
    return set(index, type, reps, null, restSeconds);
  }

  private static ExerciseSetResponse set(
      short index, SetType type, Short reps, String repsLabel, Short restSeconds) {
    return new ExerciseSetResponse(
        UuidV7.generate(),
        index,
        type,
        reps,
        repsLabel,
        null,
        false,
        null,
        null,
        null,
        null,
        null,
        restSeconds,
        true,
        null);
  }
}
