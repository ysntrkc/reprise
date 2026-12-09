package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.reprise.analytics.dto.response.TrainingSummaryResponse;
import com.reprise.analytics.dto.response.TrainingSummaryResponse.MuscleVolume;
import com.reprise.analytics.dto.response.TrainingSummaryResponse.TopExercise;
import com.reprise.exercise.ExerciseMuscles;
import com.reprise.session.dto.response.SummarySet;

class TrainingSummaryCalculatorTest {
  private static final LocalDate FROM = LocalDate.parse("2026-09-08");
  private static final LocalDate TO = LocalDate.parse("2026-10-05");
  private static final UUID X = id(1);
  private static final UUID Y = id(2);
  private static final UUID Z = id(3);
  private static final UUID S1 = id(101);
  private static final UUID S2 = id(102);

  @Test
  void should_countWarmupOnlySessionAsSessionButAddNoVolume_when_onlyWarmupsLogged() {
    // Given / When
    var result =
        compute(List.of(set(X, "STRENGTH", "WARMUP")), muscles(List.of("chest"), List.of()));
    // Then
    assertThat(result.sessions().completed()).isEqualTo(1);
    assertThat(result.sessions().activeWeeks()).isEqualTo(1);
    assertThat(result.volume().muscles()).isEmpty();
    assertThat(result.topExercises()).isEmpty();
  }

  @Test
  void should_countDropAndFailureAndExcludeWarmup_when_classifyingHardSets() {
    // Given / When
    var result =
        compute(
            List.of(
                set(X, "STRENGTH", "WORKING"),
                set(X, "STRENGTH", "DROP"),
                set(X, "STRENGTH", "FAILURE"),
                set(X, "STRENGTH", "WARMUP")),
            muscles(List.of("chest"), List.of()));
    // Then
    assertVolume(result, "chest", "3.0", "0.8");
    assertThat(result.topExercises().getFirst().workingSets()).isEqualTo(3);
  }

  @Test
  void should_excludeCardioAndIncludeHold_when_countingMuscleVolume() {
    // Given / When
    var result =
        compute(
            List.of(set(X, "CARDIO", "WORKING"), set(X, "HOLD", "WORKING")),
            muscles(List.of("chest"), List.of()));
    // Then
    assertVolume(result, "chest", "1.0", "0.3");
  }

  @Test
  void should_creditPrimaryOneAndSecondaryHalf_when_exerciseHasBoth() {
    // Given / When
    var result =
        compute(
            List.of(set(X, "STRENGTH", "WORKING")), muscles(List.of("chest"), List.of("triceps")));
    // Then
    assertVolume(result, "chest", "1.0", "0.3");
    assertVolume(result, "triceps", "0.5", "0.1");
  }

  @Test
  void should_creditPrimaryOnly_when_muscleListedInBothLists() {
    // Given / When
    var result =
        compute(
            List.of(set(X, "STRENGTH", "WORKING")), muscles(List.of("chest"), List.of(" Chest ")));
    // Then
    assertVolume(result, "chest", "1.0", "0.3");
  }

  @Test
  void should_creditOnce_when_primaryListRepeatsAMuscleWithDifferentCaseAndSpaces() {
    // Given / When
    var result =
        compute(
            List.of(set(X, "STRENGTH", "WORKING")),
            muscles(List.of("Chest", " chest ", " "), List.of("", "TRICEPS", " triceps ")));
    // Then
    assertVolume(result, "chest", "1.0", "0.3");
    assertVolume(result, "triceps", "0.5", "0.1");
  }

  @Test
  void should_countUnattributed_when_exerciseIdNullOrUnknownOrWithoutMuscles() {
    // Given / When
    var result =
        compute(
            List.of(
                set(null, "STRENGTH", "WORKING"),
                set(Y, "HOLD", "DROP"),
                set(X, "STRENGTH", "FAILURE")),
            muscles(List.of(" "), List.of("")));
    // Then
    assertThat(result.volume().unattributedSets()).isEqualTo(3);
    assertThat(result.volume().muscles()).isEmpty();
  }

  @Test
  void should_roundSetsPerWeekHalfUp_when_rateHasMoreDecimals() {
    // Given
    var sets = new ArrayList<SummarySet>();
    add(sets, S1, X, "STRENGTH", "WORKING", 21);
    add(sets, S1, Y, "STRENGTH", "WORKING", 1);
    // When
    var result =
        compute(
            sets,
            Map.of(
                X,
                new ExerciseMuscles(List.of("chest"), List.of()),
                Y,
                new ExerciseMuscles(List.of(), List.of("chest"))));
    // Then: 21.5 / 4 = 5.375; the shared fixture also pins the exact 1.25 half-up tie.
    assertVolume(result, "chest", "21.5", "5.4");
    var quarterRate =
        TrainingSummaryCalculator.compute(
            FROM,
            FROM.plusDays(13),
            List.of(FROM),
            List.of(set(X, "STRENGTH", "WORKING")),
            muscles(List.of(), List.of("chest")),
            names());
    assertVolume(quarterRate, "chest", "0.5", "0.3");
  }

  @Test
  void should_listNotTrainedInCanonicalOrder_when_someMusclesTrained() {
    // Given / When
    var result =
        compute(
            List.of(set(X, "STRENGTH", "WORKING")),
            muscles(List.of("chest", "rotator cuff"), List.of()));
    // Then
    assertThat(result.volume().notTrained())
        .containsExactly(
            "abdominals",
            "abductors",
            "adductors",
            "biceps",
            "calves",
            "forearms",
            "glutes",
            "hamstrings",
            "lats",
            "lower back",
            "middle back",
            "neck",
            "quadriceps",
            "shoulders",
            "traps",
            "triceps");
    assertThat(result.volume().muscles())
        .extracting(MuscleVolume::muscle)
        .containsExactly("chest", "rotator cuff");
  }

  @Test
  void should_orderAndCapTopExercises_when_moreThanTenExercises() {
    // Given: equal sets; Y spans two sessions, others one; reverse insertion tests UUID ordering.
    var sets = new ArrayList<SummarySet>();
    for (int i = 12; i >= 1; i--) {
      add(sets, S1, id(i), "STRENGTH", "WORKING", 1);
      add(sets, i == 2 ? S2 : S1, id(i), "STRENGTH", "WORKING", 1);
    }
    // When
    var result = compute(sets, Map.of());
    // Then
    assertThat(result.topExercises())
        .extracting(TopExercise::exerciseId)
        .containsExactly(Y, X, Z, id(4), id(5), id(6), id(7), id(8), id(9), id(10));
    assertThat(result.topExercises().getFirst().sessions()).isEqualTo(2);
    assertThat(result.topExercises().get(1).sessions()).isEqualTo(1);
    assertThat(result.topExercises().getFirst().exerciseName()).isEqualTo("Exercise 2");
  }

  @Test
  void should_rankByWorkingSetsBeforeSessions_when_oneHasMoreSetsInFewerSessions() {
    // Given: X has 3 working sets in 1 session; Y has 2 working sets across 2 sessions.
    var sets = new ArrayList<SummarySet>();
    add(sets, S1, X, "STRENGTH", "WORKING", 3);
    add(sets, S1, Y, "STRENGTH", "WORKING", 1);
    add(sets, S2, Y, "STRENGTH", "WORKING", 1);

    // When
    var result = compute(sets, Map.of());

    // Then
    assertThat(result.topExercises()).extracting(TopExercise::exerciseId).containsExactly(X, Y);
    assertThat(result.topExercises().get(0).workingSets()).isEqualTo(3);
    assertThat(result.topExercises().get(0).sessions()).isEqualTo(1);
    assertThat(result.topExercises().get(1).workingSets()).isEqualTo(2);
    assertThat(result.topExercises().get(1).sessions()).isEqualTo(2);
  }

  @Test
  void should_includeCardioInTopExercises_when_cardioIsMostDone() {
    // Given / When
    var result =
        compute(
            List.of(
                set(X, "STRENGTH", "WORKING"),
                set(Y, "CARDIO", "WORKING"),
                set(Y, "CARDIO", "DROP")),
            Map.of());
    // Then
    assertThat(result.topExercises()).extracting(TopExercise::exerciseId).containsExactly(Y, X);
  }

  @Test
  void should_useFallbackName_when_exerciseNameMissing() {
    // Given: no name was found for the exercise
    var sets = List.of(set(X, "STRENGTH", "WORKING"));
    // When
    var result =
        TrainingSummaryCalculator.compute(FROM, TO, List.of(FROM), sets, Map.of(), Map.of());
    // Then
    assertThat(result.topExercises().getFirst().exerciseName()).isEqualTo("Unknown exercise");
  }

  @Test
  void should_returnOneWeekStartingMonday_when_rangeIsASingleSunday() {
    // Given / When
    var result = dates("2026-10-04", "2026-10-04", "2026-10-04");
    // Then
    assertWeeks(result, "2026-09-28");
    assertThat(result.days()).isEqualTo(1);
    assertThat(result.sessions().perWeek()).isEqualByComparingTo("7.0");
  }

  @Test
  void should_returnTwoWeeksAndStreakTwo_when_rangeIsSundayToMondayWithSessionsOnBoth() {
    // Given / When
    var result = dates("2026-10-04", "2026-10-05", "2026-10-04", "2026-10-05");
    // Then
    assertWeeks(result, "2026-09-28", "2026-10-05");
    assertThat(result.sessions().longestWeekStreak()).isEqualTo(2);
    assertThat(result.sessions().activeWeeks()).isEqualTo(2);
  }

  @Test
  void should_returnFiveWeeks_when_28DaysStartOnAWednesday() {
    // Given / When
    var result = dates("2026-09-09", "2026-10-06");
    // Then
    assertWeeks(result, "2026-09-07", "2026-09-14", "2026-09-21", "2026-09-28", "2026-10-05");
    assertThat(result.days()).isEqualTo(28);
  }

  @Test
  void should_breakStreak_when_aWeekHasNoSession() {
    // Given / When
    var result =
        dates(
            "2026-09-07",
            "2026-10-18",
            "2026-09-07",
            "2026-09-14",
            "2026-09-21",
            "2026-10-05",
            "2026-10-12");
    // Then
    assertThat(result.sessions().longestWeekStreak()).isEqualTo(3);
    assertThat(result.sessions().activeWeeks()).isEqualTo(5);
    assertThat(result.sessions().totalWeeks()).isEqualTo(6);
    assertThat(result.sessions().weeks())
        .extracting(w -> w.sessions())
        .containsExactly(1, 1, 1, 0, 1, 1);
  }

  @Test
  void should_spanNewYearByMondayDates_when_rangeCrossesYears() {
    // Given / When
    var result = dates("2026-12-28", "2027-01-10", "2026-12-31", "2027-01-01", "2027-01-10");
    // Then
    assertWeeks(result, "2026-12-28", "2027-01-04");
    assertThat(result.sessions().weeks()).extracting(w -> w.sessions()).containsExactly(2, 1);
  }

  @Test
  void should_returnZeroesAndAllCanonicalNotTrained_when_noHistory() {
    // Given / When
    var result = dates("2026-09-08", "2026-10-05");
    // Then
    assertThat(result.sessions().completed()).isZero();
    assertThat(result.sessions().perWeek()).isEqualByComparingTo("0.0");
    assertThat(result.sessions().activeWeeks()).isZero();
    assertThat(result.sessions().longestWeekStreak()).isZero();
    assertThat(result.sessions().weeks()).allSatisfy(w -> assertThat(w.sessions()).isZero());
    assertThat(result.volume().muscles()).isEmpty();
    assertThat(result.volume().notTrained()).containsExactlyElementsOf(CanonicalMuscles.NAMES);
    assertThat(result.volume().unattributedSets()).isZero();
    assertThat(result.topExercises()).isEmpty();
  }

  @Test
  void should_matchThePwaBalanceFixture_when_givenTheSharedFixture() {
    // Given: shared fixture, 28 days 2026-09-08..2026-10-05; S3 has no sets.
    var muscles =
        Map.of(
            X,
            new ExerciseMuscles(List.of("chest", "Triceps "), List.of("shoulders")),
            Y,
            new ExerciseMuscles(List.of("quadriceps"), List.of("glutes", "hamstrings")),
            Z,
            new ExerciseMuscles(List.of(), List.of()));
    var sets = new ArrayList<SummarySet>();
    add(sets, S1, X, "STRENGTH", "WORKING", 3);
    add(sets, S1, X, "STRENGTH", "WARMUP", 1);
    add(sets, S1, Y, "STRENGTH", "WORKING", 2);
    add(sets, S1, Y, "STRENGTH", "FAILURE", 1);
    add(sets, S2, X, "STRENGTH", "DROP", 2);
    add(sets, S2, Y, "CARDIO", "WORKING", 2);
    add(sets, S2, null, "STRENGTH", "WORKING", 1);
    add(sets, S2, Z, "STRENGTH", "WORKING", 1);
    // When
    var result =
        TrainingSummaryCalculator.compute(
            FROM,
            TO,
            List.of(LocalDate.parse("2026-09-10"), LocalDate.parse("2026-09-24"), TO),
            sets,
            muscles,
            names());
    // Then
    assertThat(result.from()).isEqualTo(FROM);
    assertThat(result.to()).isEqualTo(TO);
    assertThat(result.days()).isEqualTo(28);
    assertThat(result.sessions().completed()).isEqualTo(3);
    assertThat(result.sessions().perWeek()).isEqualByComparingTo("0.8");
    assertThat(result.volume().unattributedSets()).isEqualTo(2);
    assertThat(result.volume().muscles())
        .extracting(MuscleVolume::muscle)
        .containsExactly("chest", "triceps", "quadriceps", "shoulders", "glutes", "hamstrings");
    assertVolume(result, "chest", "5.0", "1.3");
    assertVolume(result, "triceps", "5.0", "1.3");
    assertVolume(result, "shoulders", "2.5", "0.6");
    assertVolume(result, "quadriceps", "3.0", "0.8");
    assertVolume(result, "glutes", "1.5", "0.4");
    assertVolume(result, "hamstrings", "1.5", "0.4");
  }

  private static UUID id(int n) {
    return UUID.fromString("018f0000-0000-7000-8000-" + String.format("%012d", n));
  }

  private static SummarySet set(UUID exercise, String kind, String type) {
    return new SummarySet(S1, exercise, kind, type);
  }

  private static Map<UUID, ExerciseMuscles> muscles(List<String> primary, List<String> secondary) {
    return Map.of(X, new ExerciseMuscles(primary, secondary));
  }

  private static Map<UUID, String> names() {
    return IntStream.rangeClosed(1, 12)
        .boxed()
        .collect(
            java.util.stream.Collectors.toMap(
                TrainingSummaryCalculatorTest::id, n -> "Exercise " + n));
  }

  private static TrainingSummaryResponse compute(
      List<SummarySet> sets, Map<UUID, ExerciseMuscles> muscles) {
    return TrainingSummaryCalculator.compute(FROM, TO, List.of(FROM), sets, muscles, names());
  }

  private static TrainingSummaryResponse dates(String from, String to, String... dates) {
    return TrainingSummaryCalculator.compute(
        LocalDate.parse(from),
        LocalDate.parse(to),
        java.util.Arrays.stream(dates).map(LocalDate::parse).toList(),
        List.of(),
        Map.of(),
        Map.of());
  }

  private static void add(
      List<SummarySet> sets, UUID session, UUID exercise, String kind, String type, int count) {
    IntStream.range(0, count).forEach(i -> sets.add(new SummarySet(session, exercise, kind, type)));
  }

  private static void assertVolume(
      TrainingSummaryResponse result, String name, String total, String rate) {
    var volume =
        result.volume().muscles().stream()
            .filter(m -> m.muscle().equals(name))
            .findFirst()
            .orElseThrow();
    assertThat(volume.hardSets()).isEqualByComparingTo(new BigDecimal(total));
    assertThat(volume.setsPerWeek()).isEqualByComparingTo(new BigDecimal(rate));
  }

  private static void assertWeeks(TrainingSummaryResponse result, String... starts) {
    assertThat(result.sessions().totalWeeks()).isEqualTo(starts.length);
    assertThat(result.sessions().weeks())
        .extracting(w -> w.weekStart().toString())
        .containsExactly(starts);
  }
}
