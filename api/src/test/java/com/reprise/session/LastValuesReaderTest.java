package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.LastValuesResponse;

/**
 * The top-set ranking, in isolation. It derives as little as possible on purpose: {@code perSide}
 * is not doubled and {@code repsLabel} is never parsed, because both belong to F-10's load
 * calculation and deciding them here would ship a number the metrics package would then have to
 * agree with or contradict.
 *
 * <p>{@code should_returnEmptyItems_when_noRequestedIdIsVisible} covers {@link
 * LastValuesReader#read} rather than {@code topSet} — the one path in this class that needs the
 * repositories mocked, to prove the empty-visibility short-circuit never reaches Task 3's native
 * {@code IN (:exerciseIds)} query, whose behaviour on an empty collection is undefined.
 */
@ExtendWith(MockitoExtension.class)
class LastValuesReaderTest {

  @Mock private WorkoutSessionRepository workoutSessionRepository;
  @Mock private SessionExerciseRepository sessionExerciseRepository;
  @Mock private ExerciseSetRepository exerciseSetRepository;
  @Mock private ExerciseVisibility exerciseVisibility;
  @Mock private SessionMapper sessionMapper;

  private static ExerciseSetResponse set(
      short index, SetType type, Short reps, String weight, boolean perSide) {
    return new ExerciseSetResponse(
        UuidV7.generate(),
        index,
        type,
        reps,
        null,
        weight == null ? null : new BigDecimal(weight),
        perSide,
        null,
        null,
        null,
        null,
        null,
        null,
        true,
        null);
  }

  @Test
  void should_pickTheHeaviest_when_setsCarryDifferentWeights() {
    // given
    ExerciseSetResponse light = set((short) 0, SetType.WORKING, (short) 12, "40.00", false);
    ExerciseSetResponse heavy = set((short) 1, SetType.WORKING, (short) 8, "42.50", false);

    // when
    ExerciseSetResponse top = LastValuesReader.topSet(List.of(light, heavy));

    // then
    assertThat(top).isEqualTo(heavy);
  }

  @Test
  void should_excludeAWarmUp_when_itIsTheHeaviestSet() {
    // given
    ExerciseSetResponse warmUp = set((short) 0, SetType.WARMUP, (short) 5, "60.00", false);
    ExerciseSetResponse working = set((short) 1, SetType.WORKING, (short) 10, "40.00", false);

    // when
    ExerciseSetResponse top = LastValuesReader.topSet(List.of(warmUp, working));

    // then
    assertThat(top).isEqualTo(working);
  }

  @Test
  void should_countADropSetAndAFailureSet_when_rankingEligibleSets() {
    // given
    ExerciseSetResponse working = set((short) 0, SetType.WORKING, (short) 10, "40.00", false);
    ExerciseSetResponse drop = set((short) 1, SetType.DROP, (short) 6, "45.00", false);
    ExerciseSetResponse failure = set((short) 2, SetType.FAILURE, (short) 4, "50.00", false);

    // when
    ExerciseSetResponse top = LastValuesReader.topSet(List.of(working, drop, failure));

    // then
    assertThat(top).isEqualTo(failure);
  }

  @Test
  void should_preferTheHigherReps_when_twoSetsShareAWeight() {
    // given
    ExerciseSetResponse fewer = set((short) 0, SetType.WORKING, (short) 8, "40.00", false);
    ExerciseSetResponse more = set((short) 1, SetType.WORKING, (short) 12, "40.00", false);

    // when
    ExerciseSetResponse top = LastValuesReader.topSet(List.of(fewer, more));

    // then
    assertThat(top).isEqualTo(more);
  }

  @Test
  void should_preferTheLowerSetIndex_when_weightAndRepsBothTie() {
    // given
    ExerciseSetResponse first = set((short) 0, SetType.WORKING, (short) 10, "40.00", false);
    ExerciseSetResponse second = set((short) 1, SetType.WORKING, (short) 10, "40.00", false);

    // when
    ExerciseSetResponse top = LastValuesReader.topSet(List.of(second, first));

    // then
    assertThat(top).isEqualTo(first);
  }

  @Test
  void should_notDoubleAPerSideWeight_when_rankingAgainstABarbellSet() {
    // given — 40 per side is not treated as 80; that rule is F-10's, about total volume
    ExerciseSetResponse perSide = set((short) 0, SetType.WORKING, (short) 10, "40.00", true);
    ExerciseSetResponse barbell = set((short) 1, SetType.WORKING, (short) 10, "60.00", false);

    // when
    ExerciseSetResponse top = LastValuesReader.topSet(List.of(perSide, barbell));

    // then
    assertThat(top).isEqualTo(barbell);
  }

  @Test
  void should_beNull_when_noEligibleSetCarriesAWeight() {
    // given — a cardio exercise: duration and distance, no load
    ExerciseSetResponse cardio = set((short) 0, SetType.WORKING, null, null, false);

    // when, then
    assertThat(LastValuesReader.topSet(List.of(cardio))).isNull();
  }

  @Test
  void should_beNull_when_everySetIsAWarmUp() {
    // given
    ExerciseSetResponse warmUp = set((short) 0, SetType.WARMUP, (short) 5, "20.00", false);

    // when, then
    assertThat(LastValuesReader.topSet(List.of(warmUp))).isNull();
  }

  @Test
  void should_beNull_when_thereAreNoSets() {
    // given, when, then
    assertThat(LastValuesReader.topSet(List.of())).isNull();
  }

  @Test
  void should_ignoreAWeightlessSet_when_anotherCarriesAWeight() {
    // given
    ExerciseSetResponse weightless = set((short) 0, SetType.WORKING, (short) 10, null, false);
    ExerciseSetResponse loaded = set((short) 1, SetType.WORKING, (short) 10, "30.00", false);

    // when
    ExerciseSetResponse top = LastValuesReader.topSet(Arrays.asList(weightless, loaded));

    // then
    assertThat(top).isEqualTo(loaded);
  }

  @Test
  void should_treatAnAbsentRepCountAsLowest_when_breakingAWeightTie() {
    // given
    ExerciseSetResponse noReps = set((short) 0, SetType.WORKING, null, "40.00", false);
    ExerciseSetResponse withReps = set((short) 1, SetType.WORKING, (short) 6, "40.00", false);

    // when
    ExerciseSetResponse top = LastValuesReader.topSet(List.of(noReps, withReps));

    // then
    assertThat(top).isEqualTo(withReps);
  }

  /**
   * Task 3's native {@code findLastCompletedPerExercise} query binds {@code exerciseIds} into a
   * Postgres {@code IN (:exerciseIds)} directly rather than through a Spring Data derived {@code
   * …In(…)}, so an empty collection has no documented behaviour there. {@code read} must never call
   * it with one — this proves the guard by asserting zero repository interactions, not merely an
   * empty response a differently-broken implementation could also produce.
   */
  @Test
  void should_returnEmptyItems_when_noRequestedIdIsVisible() {
    // given
    UUID userId = UuidV7.generate();
    UUID exerciseId = UuidV7.generate();
    LastValuesCriteria criteria = new LastValuesCriteria(List.of(exerciseId));
    when(exerciseVisibility.visibleIds(userId, criteria.exerciseIds())).thenReturn(Set.of());
    LastValuesReader reader =
        new LastValuesReader(
            workoutSessionRepository,
            sessionExerciseRepository,
            exerciseSetRepository,
            exerciseVisibility,
            sessionMapper);

    // when
    LastValuesResponse response = reader.read(userId, criteria);

    // then
    assertThat(response.items()).isEmpty();
    verifyNoInteractions(
        workoutSessionRepository, sessionExerciseRepository, exerciseSetRepository);
  }
}
