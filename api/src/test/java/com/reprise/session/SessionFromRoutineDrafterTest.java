package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.RoutineExerciseKind;
import com.reprise.routine.RoutineTemplate;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.DraftSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseLastValues;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.LastValuesResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * The from-routine route composes a session from a routine row and history rows that may predate
 * the numeric bounds, so the composed request is validated before the preview or the insert.
 */
@ExtendWith(MockitoExtension.class)
class SessionFromRoutineDrafterTest {

  private static final Instant NOW = Instant.parse("2026-09-30T10:00:00Z");
  private static final String CONTEXT = "routine or session history";

  @Mock private RoutineTemplate routineTemplate;
  @Mock private LastValuesReader lastValuesReader;
  @Mock private SessionWritePipeline sessionWritePipeline;
  @Mock private SessionExerciseResolver sessionExerciseResolver;
  @Mock private PlaceLinkResolver placeLinkResolver;

  private ValidatorFactory validatorFactory;
  private SessionFromRoutineDrafter drafter;

  @BeforeEach
  void setUp() {
    validatorFactory = Validation.buildDefaultValidatorFactory();
    drafter =
        new SessionFromRoutineDrafter(
            routineTemplate,
            lastValuesReader,
            sessionWritePipeline,
            sessionExerciseResolver,
            Clock.fixed(NOW, ZoneOffset.UTC),
            placeLinkResolver,
            validatorFactory.getValidator(),
            new SessionMapperImpl());
  }

  @AfterEach
  void tearDown() {
    validatorFactory.close();
  }

  private static RoutineExerciseResponse entry(
      UUID exerciseId, Short targetSets, String targetReps, Short targetRest) {
    return new RoutineExerciseResponse(
        UuidV7.generate(),
        exerciseId,
        exerciseId == null ? "Bench" : null,
        (short) 0,
        RoutineExerciseKind.STRENGTH,
        null,
        false,
        targetSets,
        targetReps,
        targetRest,
        null,
        null,
        null,
        null,
        null);
  }

  private static RoutineDetailResponse routine(UUID id, RoutineExerciseResponse... entries) {
    return new RoutineDetailResponse(
        id, "Push", null, null, false, null, 0, null, List.of(entries), null);
  }

  private static ExerciseSetResponse historySet(Short reps, Short rest) {
    return new ExerciseSetResponse(
        UuidV7.generate(),
        (short) 0,
        SetType.WORKING,
        reps,
        null,
        new BigDecimal("40.00"),
        false,
        null,
        null,
        null,
        null,
        null,
        rest,
        true,
        null);
  }

  private void history(UUID user, UUID exerciseId, ExerciseSetResponse set) {
    ExerciseLastValues last =
        new ExerciseLastValues(exerciseId, UuidV7.generate(), null, set, List.of(set));
    given(lastValuesReader.read(eq(user), any())).willReturn(new LastValuesResponse(List.of(last)));
  }

  private void assertRefusal(UUID user, UUID routineId, boolean dryRun, String... paths) {
    assertThatThrownBy(() -> drafter.draft(user, routineId, null, dryRun))
        .isInstanceOf(FieldViolationException.class)
        .satisfies(
            error -> {
              FieldViolationException refusal = (FieldViolationException) error;
              assertThat(refusal.errors()).extracting(e -> e.get("field")).contains(paths);
              assertThat(refusal.detail()).contains(CONTEXT);
            });
    verifyNoInteractions(placeLinkResolver, sessionWritePipeline);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void should_refuseBeforePreviewOrInsert_when_aRoutineCarriesNegativeRest(boolean dryRun) {
    // Given
    UUID user = UuidV7.generate();
    UUID routineId = UuidV7.generate();
    given(routineTemplate.forOwner(user, routineId))
        .willReturn(routine(routineId, entry(null, (short) 1, null, (short) -1)));
    // When / Then
    assertRefusal(
        user,
        routineId,
        dryRun,
        "exercises[0].targetRestSeconds",
        "exercises[0].sets[0].restSeconds");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void should_refuseBeforePreviewOrInsert_when_historyCarriesNegativeReps(boolean dryRun) {
    // Given
    UUID user = UuidV7.generate();
    UUID routineId = UuidV7.generate();
    UUID exerciseId = UuidV7.generate();
    given(routineTemplate.forOwner(user, routineId))
        .willReturn(routine(routineId, entry(exerciseId, null, null, null)));
    history(user, exerciseId, historySet((short) -1, null));
    // When / Then
    assertRefusal(user, routineId, dryRun, "exercises[0].sets[0].reps");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void should_refuseBeforePreviewOrInsert_when_historyCarriesNegativeRest(boolean dryRun) {
    // Given
    UUID user = UuidV7.generate();
    UUID routineId = UuidV7.generate();
    UUID exerciseId = UuidV7.generate();
    given(routineTemplate.forOwner(user, routineId))
        .willReturn(routine(routineId, entry(exerciseId, null, null, null)));
    history(user, exerciseId, historySet((short) 5, (short) -1));
    // When / Then
    assertRefusal(user, routineId, dryRun, "exercises[0].sets[0].restSeconds");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void should_refuseBeforePreviewOrInsert_when_aLegacyRoutineHasNegativeTargetSets(boolean dryRun) {
    // Given
    UUID user = UuidV7.generate();
    UUID routineId = UuidV7.generate();
    given(routineTemplate.forOwner(user, routineId))
        .willReturn(routine(routineId, entry(null, (short) -1, null, null)));
    // When / Then
    assertRefusal(user, routineId, dryRun, "exercises[0].targetSets");
  }

  @Test
  void should_previewTheSession_when_zeroAndAbsentValuesAreComposed() {
    // Given
    UUID user = UuidV7.generate();
    UUID routineId = UuidV7.generate();
    given(routineTemplate.forOwner(user, routineId))
        .willReturn(
            routine(
                routineId, entry(null, (short) 0, null, (short) 0), entry(null, null, null, null)));
    given(sessionExerciseResolver.inDenseOrderWithSets(any()))
        .willAnswer(call -> call.getArgument(0));
    // When
    WorkoutSessionResponse preview = drafter.draft(user, routineId, null, true);
    // Then
    assertThat(preview.exercises()).hasSize(2);
    assertThat(preview.exercises().get(0).targetSets()).isZero();
    assertThat(preview.exercises().get(0).targetRestSeconds()).isZero();
    verifyNoInteractions(sessionWritePipeline);
  }

  @Test
  void should_insertTheComposedSession_when_everyValueIsNonNegative() {
    // Given
    UUID user = UuidV7.generate();
    UUID routineId = UuidV7.generate();
    given(routineTemplate.forOwner(user, routineId))
        .willReturn(routine(routineId, entry(null, (short) 0, null, (short) 0)));
    // When
    drafter.draft(user, routineId, new DraftSessionRequest(null, null, null, null), false);
    // Then
    ArgumentCaptor<CreateSessionRequest> captured =
        ArgumentCaptor.forClass(CreateSessionRequest.class);
    verify(sessionWritePipeline)
        .insert(eq(user), captured.capture(), eq(false), eq(routineId), eq(null));
    SessionExerciseFields exercise = captured.getValue().exercises().get(0);
    assertThat(exercise.targetSets()).isZero();
    assertThat(exercise.targetRestSeconds()).isZero();
  }

  private static ExerciseSetFields denseSet(short index, Boolean flag) {
    return new ExerciseSetFields(
        UuidV7.generate(),
        index,
        SetType.DROP,
        (short) 8,
        "8-10",
        new BigDecimal("42.50"),
        flag,
        45,
        new BigDecimal("1.250"),
        (short) 90,
        new BigDecimal("2.0"),
        new BigDecimal("8.0"),
        (short) 120,
        flag,
        "set note");
  }

  private static SessionExerciseFields denseExercise(
      short index, UUID supersetGroup, Boolean flag, ExerciseSetFields set) {
    return new SessionExerciseFields(
        UuidV7.generate(),
        UuidV7.generate(),
        "Custom " + index,
        index,
        SessionExerciseKind.CARDIO,
        supersetGroup,
        flag,
        (short) 3,
        (short) 10,
        null,
        new BigDecimal("60.00"),
        30,
        (short) 75,
        "exercise note",
        List.of(set));
  }

  private static ExerciseSetResponse expectedSet(ExerciseSetFields set, boolean flag) {
    return new ExerciseSetResponse(
        set.id(),
        set.setIndex(),
        set.setType(),
        set.reps(),
        set.repsLabel(),
        set.weightKg(),
        flag,
        set.durationSeconds(),
        set.distanceKm(),
        set.rpm(),
        set.rir(),
        set.rpe(),
        set.restSeconds(),
        flag,
        set.note());
  }

  private static SessionExerciseResponse expectedExercise(
      SessionExerciseFields entry, UUID supersetGroup, boolean flag) {
    return new SessionExerciseResponse(
        entry.id(),
        entry.exerciseId(),
        entry.customName(),
        entry.orderIndex(),
        entry.kind(),
        supersetGroup,
        flag,
        entry.targetSets(),
        entry.targetReps(),
        null,
        entry.targetWeightKg(),
        entry.targetDurationSeconds(),
        entry.targetRestSeconds(),
        entry.note(),
        List.of(expectedSet(entry.sets().get(0), flag)));
  }

  @Test
  void should_previewEveryFieldAndOnlySharedSupersetKeys_when_entriesAreDense() {
    // Given: the first two entries share a key, the third holds a key no neighbour shares, and
    // every flag is stated
    UUID user = UuidV7.generate();
    UUID routineId = UuidV7.generate();
    UUID paired = UuidV7.generate();
    given(routineTemplate.forOwner(user, routineId))
        .willReturn(routine(routineId, entry(null, (short) 0, null, (short) 0)));
    List<SessionExerciseFields> dense =
        List.of(
            denseExercise((short) 0, paired, true, denseSet((short) 0, true)),
            denseExercise((short) 1, paired, true, denseSet((short) 0, true)),
            denseExercise((short) 2, UuidV7.generate(), true, denseSet((short) 0, true)));
    given(sessionExerciseResolver.inDenseOrderWithSets(any())).willReturn(dense);
    // When
    WorkoutSessionResponse preview = drafter.draft(user, routineId, null, true);
    // Then
    assertThat(preview.exercises())
        .containsExactly(
            expectedExercise(dense.get(0), paired, true),
            expectedExercise(dense.get(1), paired, true),
            expectedExercise(dense.get(2), null, true));
  }

  @Test
  void should_previewFalse_when_theBooleanFlagsAreAbsent() {
    // Given: bodyweight, perSide and completed all null, as a payload that never stated them
    UUID user = UuidV7.generate();
    UUID routineId = UuidV7.generate();
    given(routineTemplate.forOwner(user, routineId))
        .willReturn(routine(routineId, entry(null, (short) 0, null, (short) 0)));
    SessionExerciseFields unflagged =
        denseExercise((short) 0, null, null, denseSet((short) 0, null));
    given(sessionExerciseResolver.inDenseOrderWithSets(any())).willReturn(List.of(unflagged));
    // When
    WorkoutSessionResponse preview = drafter.draft(user, routineId, null, true);
    // Then
    assertThat(preview.exercises()).containsExactly(expectedExercise(unflagged, null, false));
  }
}
