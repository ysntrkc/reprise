package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import com.reprise.common.util.UuidV7;
import com.reprise.routine.RoutineExerciseKind;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseLastValues;
import com.reprise.session.dto.response.ExerciseSetResponse;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One test per row of the prefill table in the Task 7 brief: a routine plus what its exercises
 * weighed last time, composed into the session a user is about to perform. Fixed constants stand in
 * for "now" throughout — {@link AmbientClockGuardTest} forbids reading the system clock from test
 * fixtures the same as from production code.
 */
class SessionDraftFactoryTest {

  private static final LocalDate PERFORMED_ON = LocalDate.of(2026, 3, 14);
  private static final LocalDate LAST_PERFORMED_ON = LocalDate.of(2026, 3, 7);
  private static final Instant UPDATED_AT = Instant.parse("2026-03-01T00:00:00Z");
  private static final UUID SESSION = UuidV7.generate();
  private static final LocalDate DAY = PERFORMED_ON;
  private static final UUID EXERCISE = UuidV7.generate();

  static Stream<Arguments> perSetCases() throws Exception {
    try (InputStream in =
        SessionDraftFactoryTest.class.getResourceAsStream(
            "/contract/session-from-routine-per-set.json")) {
      List<Arguments> cases = new ArrayList<>();
      for (JsonNode each : JsonMapper.builder().build().readTree(in).get("cases")) {
        cases.add(Arguments.of(each.get("name").asString(), each));
      }
      return cases.stream();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("perSetCases")
  void should_composePerSetTargetsFromSharedFixture(String name, JsonNode example) {
    JsonMapper json =
        JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    RoutineExerciseResponse entry =
        json.treeToValue(example.get("entry"), RoutineExerciseResponse.class);
    List<ExerciseSetResponse> previous = new ArrayList<>();
    if (!example.get("history").isNull()) {
      for (JsonNode source : example.get("history")) {
        previous.add(
            set(
                (short) previous.size(),
                source.has("setType")
                    ? SetType.valueOf(source.get("setType").asString())
                    : SetType.WORKING,
                (short) source.get("reps").asInt(),
                source.get("weightKg").isNull() ? null : source.get("weightKg").asString(),
                false,
                (short) 90));
      }
    }
    RoutineDetailResponse routine = routine(List.of(entry));
    SessionExerciseFields actual =
        SessionDraftFactory.compose(
                routine,
                previous.isEmpty()
                    ? Map.of()
                    : Map.of(entry.exerciseId(), lastValues(entry.exerciseId(), previous)),
                SESSION,
                DAY,
                null,
                null)
            .exercises()
            .get(0);
    JsonNode expected = example.get("expected");
    assertThat(actual.sets()).hasSize(3);
    for (int i = 0; i < 3; i++) {
      ExerciseSetFields set = actual.sets().get(i);
      JsonNode reps = expected.get("reps").get(i);
      if (reps.isNull()) assertThat(set.reps()).as(name + " reps " + i).isNull();
      else assertThat(set.reps()).as(name + " reps " + i).isEqualTo((short) reps.asInt());
      assertThat(json.<JsonNode>valueToTree(set.repsLabel()))
          .isEqualTo(expected.get("repsLabel").get(i));
      JsonNode weight = expected.get("weightKg").get(i);
      if (weight.isNull()) assertThat(set.weightKg()).isNull();
      else assertThat(set.weightKg()).isEqualByComparingTo(weight.asString());
    }
    JsonNode frozenReps = expected.get("targetReps");
    if (frozenReps.isNull()) assertThat(actual.targetReps()).isNull();
    else assertThat(actual.targetReps()).isEqualTo((short) frozenReps.asInt());
    assertThat(json.<JsonNode>valueToTree(actual.targetSetReps()))
        .isEqualTo(expected.get("targetSetReps"));
    JsonNode weight = expected.get("targetWeightKg");
    if (weight.isNull()) assertThat(actual.targetWeightKg()).isNull();
    else assertThat(actual.targetWeightKg()).isEqualByComparingTo(weight.asString());
    JsonNode note = expected.path("note");
    assertThat(actual.note())
        .as(name + " note")
        .isEqualTo(note.isMissingNode() || note.isNull() ? null : note.asString());
  }

  @Test
  void should_takeTheSetCountFromTheRoutine_when_targetSetsIsStated() {
    // given: routine says 3, history has 4
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, (short) 3, null, null);
    Map<UUID, ExerciseLastValues> history =
        Map.of(exerciseId, lastValues(exerciseId, fourEligibleSets()));

    // when
    List<ExerciseSetFields> sets = composeOne(entry, history);

    // then
    assertThat(sets).hasSize(3);
  }

  /**
   * A routine row written before {@code RoutineExerciseFields.targetSets} carried its {@code @Max}
   * bound can still hold a {@code targetSets} above {@link ExerciseSetFields#MAX_SETS_PER_EXERCISE}
   * — this factory is the second enforcement point for exactly that row.
   */
  @Test
  void should_clampTheSetCount_when_targetSetsExceedsTheMaxSetsPerExercise() {
    // given: a routine stating more sets than one session exercise may ever carry
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry =
        entry(
            exerciseId, null, (short) (ExerciseSetFields.MAX_SETS_PER_EXERCISE + 400), null, null);

    // when
    List<ExerciseSetFields> sets = composeOne(entry, Map.of());

    // then
    assertThat(sets).hasSize(ExerciseSetFields.MAX_SETS_PER_EXERCISE);
  }

  /**
   * The lower half of the same second-line guard. {@code chk_routine_exercises_target_sets} (V25)
   * stays {@code NOT VALID} on a database whose old rows violated it, so a row written before
   * {@code RoutineExerciseFields.targetSets} carried {@code @PositiveOrZero} can still hold a
   * negative, and it reaches {@code new ArrayList<>(count)} — {@code IllegalArgumentException:
   * Illegal Capacity}, a 500 rather than a session. Clamped to zero, not one:
   * {@code @PositiveOrZero} deliberately admits zero, so zero is the nearest value the boundary
   * would have accepted.
   */
  @Test
  void should_clampTheSetCountToZero_when_targetSetsIsNegative() {
    // given: a routine row holding a set count no boundary would accept today
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, (short) -3, null, null);

    // when
    List<ExerciseSetFields> sets = composeOne(entry, Map.of());

    // then
    assertThat(sets).isEmpty();
  }

  @Test
  void should_fallBackToTheHistoryCount_when_targetSetsIsAbsent() {
    // given: routine says null, history has 4
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, null, null, null);
    Map<UUID, ExerciseLastValues> history =
        Map.of(exerciseId, lastValues(exerciseId, fourEligibleSets()));

    // when
    List<ExerciseSetFields> sets = composeOne(entry, history);

    // then
    assertThat(sets).hasSize(4);
  }

  @Test
  void should_produceOneSet_when_neitherTargetSetsNorHistoryExists() {
    // given: no target sets, and no history entry for this exercise at all
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, null, null, null);

    // when
    List<ExerciseSetFields> sets = composeOne(entry, Map.of());

    // then
    assertThat(sets).hasSize(1);
  }

  @Test
  void should_takeEachSetsValuesFromTheSameIndex_when_historyIsLongEnough() {
    // given: three eligible sets, each with its own weight, reps and rest
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, (short) 3, null, null);
    List<ExerciseSetResponse> history =
        List.of(
            set((short) 0, SetType.WORKING, (short) 12, "40.00", false, (short) 60),
            set((short) 1, SetType.WORKING, (short) 10, "42.50", false, (short) 75),
            set((short) 2, SetType.WORKING, (short) 8, "45.00", false, (short) 90));

    // when
    List<ExerciseSetFields> sets =
        composeOne(entry, Map.of(exerciseId, lastValues(exerciseId, history)));

    // then
    assertThat(sets.get(0).weightKg()).isEqualByComparingTo("40.00");
    assertThat(sets.get(0).reps()).isEqualTo((short) 12);
    assertThat(sets.get(0).restSeconds()).isEqualTo((short) 60);
    assertThat(sets.get(1).weightKg()).isEqualByComparingTo("42.50");
    assertThat(sets.get(1).reps()).isEqualTo((short) 10);
    assertThat(sets.get(1).restSeconds()).isEqualTo((short) 75);
    assertThat(sets.get(2).weightKg()).isEqualByComparingTo("45.00");
    assertThat(sets.get(2).reps()).isEqualTo((short) 8);
    assertThat(sets.get(2).restSeconds()).isEqualTo((short) 90);
  }

  @Test
  void should_repeatTheLastEligibleSet_when_theRoutineAsksForMoreThanWereDone() {
    // given: the routine wants four sets, but only two were eligible last time
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, (short) 4, null, null);
    List<ExerciseSetResponse> history =
        List.of(
            set((short) 0, SetType.WORKING, (short) 12, "40.00", false, (short) 60),
            set((short) 1, SetType.WORKING, (short) 10, "45.00", false, (short) 90));

    // when
    List<ExerciseSetFields> sets =
        composeOne(entry, Map.of(exerciseId, lastValues(exerciseId, history)));

    // then: sets 2 and 3 repeat the last eligible set (index 1), not blank and not index 0
    assertThat(sets).hasSize(4);
    assertThat(sets.get(2).weightKg()).isEqualByComparingTo("45.00");
    assertThat(sets.get(2).reps()).isEqualTo((short) 10);
    assertThat(sets.get(3).weightKg()).isEqualByComparingTo("45.00");
    assertThat(sets.get(3).reps()).isEqualTo((short) 10);
  }

  @Test
  void should_overrideRepsWithTheRoutinesTarget_when_targetRepsIsNumeric() {
    // given: the routine states a numeric target of 12, history recorded 8
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, null, "12", null);
    List<ExerciseSetResponse> history =
        List.of(set((short) 0, SetType.WORKING, (short) 8, "40.00", false, (short) 60));

    // when
    List<ExerciseSetFields> sets =
        composeOne(entry, Map.of(exerciseId, lastValues(exerciseId, history)));

    // then
    assertThat(sets.get(0).reps()).isEqualTo((short) 12);
    assertThat(sets.get(0).repsLabel()).isNull();
  }

  @Test
  void should_useRepsLabel_when_targetRepsIsNotNumeric() {
    // given: none of these parse as a positive Short, so all five fall to repsLabel
    UUID exerciseId = UuidV7.generate();
    List<ExerciseSetResponse> history =
        List.of(set((short) 0, SetType.WORKING, (short) 10, "40.00", false, (short) 60));
    Map<UUID, ExerciseLastValues> historyMap = Map.of(exerciseId, lastValues(exerciseId, history));

    for (String targetReps : List.of("8-12", "0", "-3", "12.5", "99999")) {
      // when
      List<ExerciseSetFields> sets =
          composeOne(entry(exerciseId, null, null, targetReps, null), historyMap);

      // then
      assertThat(sets.get(0).repsLabel()).as("targetReps=%s", targetReps).isEqualTo(targetReps);
      assertThat(sets.get(0).reps()).as("targetReps=%s", targetReps).isNull();
    }
  }

  @Test
  void should_overrideRestWithTheRoutinesTarget_when_targetRestSecondsIsStated() {
    // given: the routine states 120, history recorded 90
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, null, null, (short) 120);
    List<ExerciseSetResponse> history =
        List.of(set((short) 0, SetType.WORKING, (short) 10, "40.00", false, (short) 90));

    // when
    List<ExerciseSetFields> sets =
        composeOne(entry, Map.of(exerciseId, lastValues(exerciseId, history)));

    // then
    assertThat(sets.get(0).restSeconds()).isEqualTo((short) 120);
  }

  @Test
  @SuppressWarnings("unchecked")
  void should_carryNoValues_when_theEntryNamesOnlyACustomName() {
    // given: no exerciseId, so there is nothing to look up — the map must never even be asked
    RoutineExerciseResponse entry = entry(null, "Curl variation", null, null, null);
    Map<UUID, ExerciseLastValues> history = mock(Map.class);

    // when
    List<ExerciseSetFields> sets = composeOne(entry, history);

    // then
    verifyNoInteractions(history);
    assertThat(sets).hasSize(1);
    ExerciseSetFields set = sets.get(0);
    assertThat(set.weightKg()).isNull();
    assertThat(set.reps()).isNull();
    assertThat(set.repsLabel()).isNull();
    assertThat(set.perSide()).isNull();
    assertThat(set.restSeconds()).isNull();
  }

  @Test
  void should_excludeAWarmUpFromThePrefill_when_theLastSessionOpenedWithOne() {
    // given: the last session opened with a warm-up, then one working set
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, null, null, null);
    List<ExerciseSetResponse> history =
        List.of(
            set((short) 0, SetType.WARMUP, (short) 15, "20.00", false, (short) 30),
            set((short) 1, SetType.WORKING, (short) 10, "40.00", false, (short) 90));

    // when
    List<ExerciseSetFields> sets =
        composeOne(entry, Map.of(exerciseId, lastValues(exerciseId, history)));

    // then: the warm-up does not count toward the eligible history, so exactly one set is prefilled
    assertThat(sets).hasSize(1);
    assertThat(sets.get(0).weightKg()).isEqualByComparingTo("40.00");
  }

  @Test
  void should_markEverySetWorkingAndNotCompleted_when_composing() {
    // given: the history set is itself a DROP set, marked completed
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, null, null, null);
    List<ExerciseSetResponse> history =
        List.of(set((short) 0, SetType.DROP, (short) 10, "40.00", false, (short) 90));

    // when
    List<ExerciseSetFields> sets =
        composeOne(entry, Map.of(exerciseId, lastValues(exerciseId, history)));

    // then: the composed set is always WORKING and never completed, regardless of the source
    assertThat(sets.get(0).setType()).isEqualTo(SetType.WORKING);
    assertThat(sets.get(0).completed()).isFalse();
  }

  @Test
  void should_numberSetsDenselyFromZero_when_composing() {
    // given: three sets with no history behind any of them
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, (short) 3, null, null);

    // when
    List<ExerciseSetFields> sets = composeOne(entry, Map.of());

    // then
    assertThat(sets.stream().map(ExerciseSetFields::setIndex))
        .containsExactly((short) 0, (short) 1, (short) 2);
  }

  @Test
  void should_mintAnIdForEveryExerciseAndSet_when_composing() {
    // given: two exercises, each producing two sets
    UUID firstExerciseId = UuidV7.generate();
    UUID secondExerciseId = UuidV7.generate();
    RoutineExerciseResponse first = entry(firstExerciseId, null, (short) 2, null, null);
    RoutineExerciseResponse second = entry(secondExerciseId, null, (short) 2, null, null);
    RoutineDetailResponse routine = routine(List.of(first, second));

    // when
    CreateSessionRequest result =
        SessionDraftFactory.compose(
            routine, Map.of(), UuidV7.generate(), PERFORMED_ON, UuidV7.generate(), null);

    // then
    List<UUID> exerciseIds = result.exercises().stream().map(SessionExerciseFields::id).toList();
    List<UUID> setIds =
        result.exercises().stream()
            .flatMap(exercise -> exercise.sets().stream())
            .map(ExerciseSetFields::id)
            .toList();
    assertThat(exerciseIds).doesNotContainNull().doesNotHaveDuplicates();
    assertThat(setIds).doesNotContainNull().doesNotHaveDuplicates();
  }

  @Test
  void should_convertTheKindByName_when_theRoutineEntryIsCardio() {
    // given
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry =
        new RoutineExerciseResponse(
            UuidV7.generate(),
            exerciseId,
            null,
            (short) 0,
            RoutineExerciseKind.CARDIO,
            null,
            false,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    RoutineDetailResponse routine = routine(List.of(entry));

    // when
    CreateSessionRequest result =
        SessionDraftFactory.compose(
            routine, Map.of(), UuidV7.generate(), PERFORMED_ON, UuidV7.generate(), null);

    // then
    assertThat(result.exercises().get(0).kind()).isEqualTo(SessionExerciseKind.CARDIO);
  }

  @Test
  void should_copyTargetDuration_when_routineEntryPrescribesATime() {
    // given: a hold routine entry with an explicit target duration
    RoutineExerciseResponse entry =
        new RoutineExerciseResponse(
            UuidV7.generate(),
            UuidV7.generate(),
            null,
            (short) 0,
            RoutineExerciseKind.HOLD,
            null,
            false,
            null,
            null,
            null,
            45,
            null,
            null,
            null,
            null);

    // when
    CreateSessionRequest result =
        SessionDraftFactory.compose(
            routine(List.of(entry)),
            Map.of(),
            UuidV7.generate(),
            PERFORMED_ON,
            UuidV7.generate(),
            null);

    // then
    assertThat(result.exercises())
        .singleElement()
        .extracting(SessionExerciseFields::targetDurationSeconds)
        .isEqualTo(45);
  }

  @Test
  void should_carryTheRoutinesOrderOntoEachExercise_when_composing() {
    // given: two entries with distinct, non-zero order
    UUID firstExerciseId = UuidV7.generate();
    UUID secondExerciseId = UuidV7.generate();
    RoutineExerciseResponse first = entry(firstExerciseId, null, (short) 5, null, null, null);
    RoutineExerciseResponse second = entry(secondExerciseId, null, (short) 2, null, null, null);
    RoutineDetailResponse routine = routine(List.of(first, second));

    // when
    CreateSessionRequest result =
        SessionDraftFactory.compose(
            routine, Map.of(), UuidV7.generate(), PERFORMED_ON, UuidV7.generate(), null);

    // then: each composed exercise carries its source entry's orderIndex
    assertThat(result.exercises().get(0).orderIndex()).isEqualTo((short) 5);
    assertThat(result.exercises().get(1).orderIndex()).isEqualTo((short) 2);
  }

  @Test
  void should_ignoreTheHistorysRepsLabel_when_theRoutineStatesNoTargetReps() {
    // given: the history set carries a repsLabel, but the routine states no targetReps
    UUID exerciseId = UuidV7.generate();
    RoutineExerciseResponse entry = entry(exerciseId, null, null, null, null);
    List<ExerciseSetResponse> history =
        List.of(set((short) 0, SetType.WORKING, (short) 10, "8-12", "40.00", false, (short) 90));

    // when
    List<ExerciseSetFields> sets =
        composeOne(entry, Map.of(exerciseId, lastValues(exerciseId, history)));

    // then: reps comes from history, but the history's repsLabel is deliberately ignored
    assertThat(sets.get(0).reps()).isEqualTo((short) 10);
    assertThat(sets.get(0).repsLabel()).isNull();
  }

  @Test
  void should_produceNoExercises_when_theRoutineHasNoLiveEntries() {
    // given
    RoutineDetailResponse routine = routine(List.of());

    // when
    CreateSessionRequest result =
        SessionDraftFactory.compose(
            routine, Map.of(), UuidV7.generate(), PERFORMED_ON, UuidV7.generate(), null);

    // then
    assertThat(result.exercises()).isEmpty();
  }

  @Test
  void should_seedStartingWeight_when_noEligibleHistory() {
    // Given a STRENGTH entry with a starting weight and no history
    RoutineDetailResponse routine =
        routineWith(entry(EXERCISE, (short) 3, new BigDecimal("40.00")));
    // When
    CreateSessionRequest draft =
        SessionDraftFactory.compose(routine, Map.of(), SESSION, DAY, null, null);
    // Then the target and every planned set carry it
    SessionExerciseFields composed = draft.exercises().getFirst();
    assertThat(composed.targetWeightKg()).isEqualByComparingTo("40.00");
    assertThat(composed.sets())
        .extracting(ExerciseSetFields::weightKg)
        .allSatisfy(w -> assertThat(w).isEqualByComparingTo("40.00"));
  }

  @Test
  void should_ignoreStartingWeight_when_lastValuesExist() {
    // Given the same entry and one eligible WORKING set at 50 kg
    Map<UUID, ExerciseLastValues> history =
        Map.of(EXERCISE, lastValues(workingSet(new BigDecimal("50.00"))));
    // When
    CreateSessionRequest draft =
        SessionDraftFactory.compose(
            routineWith(entry(EXERCISE, (short) 2, new BigDecimal("40.00"))),
            history,
            SESSION,
            DAY,
            null,
            null);
    // Then history wins and no target weight is invented
    SessionExerciseFields composed = draft.exercises().getFirst();
    assertThat(composed.targetWeightKg()).isNull();
    assertThat(composed.sets())
        .extracting(ExerciseSetFields::weightKg)
        .allSatisfy(w -> assertThat(w).isEqualByComparingTo("50.00"));
  }

  @Test
  void should_seedStartingWeight_when_historyHasOnlyWarmups() {
    // Given history with only WARMUP sets (eligible list empty)
    Map<UUID, ExerciseLastValues> history =
        Map.of(
            EXERCISE,
            lastValues(set((short) 0, SetType.WARMUP, (short) 15, "20.00", false, (short) 30)));
    RoutineDetailResponse routine =
        routineWith(entry(EXERCISE, (short) 2, new BigDecimal("40.00")));

    // When
    CreateSessionRequest draft =
        SessionDraftFactory.compose(routine, history, SESSION, DAY, null, null);

    // Then starting weight applies
    SessionExerciseFields composed = draft.exercises().getFirst();
    assertThat(composed.targetWeightKg()).isEqualByComparingTo("40.00");
    assertThat(composed.sets())
        .extracting(ExerciseSetFields::weightKg)
        .allSatisfy(w -> assertThat(w).isEqualByComparingTo("40.00"));
  }

  @ParameterizedTest
  @EnumSource(
      value = RoutineExerciseKind.class,
      names = {"HOLD", "CARDIO"})
  void should_ignoreStartingWeight_when_entryIsNotStrength(RoutineExerciseKind kind) {
    RoutineExerciseResponse entry =
        new RoutineExerciseResponse(
            UuidV7.generate(),
            EXERCISE,
            null,
            (short) 0,
            kind,
            null,
            false,
            (short) 2,
            null,
            null,
            null,
            new BigDecimal("20.00"),
            null,
            null,
            null);
    SessionExerciseFields composed =
        SessionDraftFactory.compose(routineWith(entry), Map.of(), SESSION, DAY, null, null)
            .exercises()
            .getFirst();
    assertThat(composed.targetWeightKg()).isNull();
    assertThat(composed.sets())
        .hasSize(2)
        .extracting(ExerciseSetFields::weightKg)
        .containsOnlyNulls();
  }

  // --- fixtures ---------------------------------------------------------------------------------

  private static List<ExerciseSetFields> composeOne(
      RoutineExerciseResponse entry, Map<UUID, ExerciseLastValues> history) {
    RoutineDetailResponse routine = routine(List.of(entry));
    CreateSessionRequest result =
        SessionDraftFactory.compose(
            routine, history, UuidV7.generate(), PERFORMED_ON, UuidV7.generate(), null);
    return result.exercises().get(0).sets();
  }

  private static RoutineDetailResponse routine(List<RoutineExerciseResponse> exercises) {
    return new RoutineDetailResponse(
        UuidV7.generate(),
        "Push Day",
        null,
        UuidV7.generate(),
        false,
        null,
        1,
        UPDATED_AT,
        exercises,
        null);
  }

  private static RoutineDetailResponse routineWith(RoutineExerciseResponse... entries) {
    return routine(List.of(entries));
  }

  private static RoutineExerciseResponse entry(
      UUID exerciseId, Short targetSets, BigDecimal targetWeightKg) {
    return new RoutineExerciseResponse(
        UuidV7.generate(),
        exerciseId,
        null,
        (short) 0,
        RoutineExerciseKind.STRENGTH,
        null,
        false,
        targetSets,
        null,
        null,
        null,
        targetWeightKg,
        null,
        null,
        null);
  }

  private static RoutineExerciseResponse entry(
      UUID exerciseId,
      String customName,
      Short targetSets,
      String targetReps,
      Short targetRestSeconds) {
    return entry(exerciseId, customName, (short) 0, targetSets, targetReps, targetRestSeconds);
  }

  private static RoutineExerciseResponse entry(
      UUID exerciseId,
      String customName,
      short orderIndex,
      Short targetSets,
      String targetReps,
      Short targetRestSeconds) {
    return new RoutineExerciseResponse(
        UuidV7.generate(),
        exerciseId,
        customName,
        orderIndex,
        RoutineExerciseKind.STRENGTH,
        null,
        false,
        targetSets,
        targetReps,
        targetRestSeconds,
        null,
        null,
        null,
        null,
        null);
  }

  private static ExerciseLastValues lastValues(UUID exerciseId, List<ExerciseSetResponse> sets) {
    return new ExerciseLastValues(exerciseId, UuidV7.generate(), LAST_PERFORMED_ON, null, sets);
  }

  private static ExerciseLastValues lastValues(ExerciseSetResponse... sets) {
    return lastValues(EXERCISE, List.of(sets));
  }

  private static ExerciseSetResponse workingSet(BigDecimal weightKg) {
    return set((short) 0, SetType.WORKING, (short) 10, weightKg.toPlainString(), false, (short) 90);
  }

  private static List<ExerciseSetResponse> fourEligibleSets() {
    return List.of(
        set((short) 0, SetType.WORKING, (short) 10, "40.00", false, (short) 90),
        set((short) 1, SetType.WORKING, (short) 10, "40.00", false, (short) 90),
        set((short) 2, SetType.WORKING, (short) 10, "40.00", false, (short) 90),
        set((short) 3, SetType.WORKING, (short) 10, "40.00", false, (short) 90));
  }

  private static ExerciseSetResponse set(
      short index, SetType type, Short reps, String weightKg, boolean perSide, Short restSeconds) {
    return set(index, type, reps, null, weightKg, perSide, restSeconds);
  }

  private static ExerciseSetResponse set(
      short index,
      SetType type,
      Short reps,
      String repsLabel,
      String weightKg,
      boolean perSide,
      Short restSeconds) {
    return new ExerciseSetResponse(
        UuidV7.generate(),
        index,
        type,
        reps,
        repsLabel,
        weightKg == null ? null : new BigDecimal(weightKg),
        perSide,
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
