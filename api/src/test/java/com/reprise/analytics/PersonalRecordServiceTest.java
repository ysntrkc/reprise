package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.analytics.dto.response.PersonalRecordResponse;
import com.reprise.analytics.metric.DistanceMetric;
import com.reprise.analytics.metric.DurationMetric;
import com.reprise.analytics.metric.EstimatedOneRepMaxMetric;
import com.reprise.analytics.metric.TopSetWeightMetric;
import com.reprise.analytics.metric.TotalVolumeMetric;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SetEntry;

@ExtendWith(MockitoExtension.class)
class PersonalRecordServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID EXERCISE = UUID.randomUUID();

  @Mock private SessionReader sessions;
  @Mock private ExerciseVisibility visibility;

  private PersonalRecordService service;

  @BeforeEach
  void setUp() {
    // Seven collaborators via @RequiredArgsConstructor: two mocked, five real metric instances —
    // @InjectMocks would leave the metrics null and NPE at runtime.
    service =
        new PersonalRecordService(
            sessions,
            visibility,
            new TopSetWeightMetric(),
            new TotalVolumeMetric(),
            new EstimatedOneRepMaxMetric(),
            new DurationMetric(),
            new DistanceMetric());
  }

  private SetEntry set(UUID session, LocalDate on, Short reps, String weight, Integer seconds) {
    return set(session, on, reps, weight, seconds, (short) 0);
  }

  private SetEntry set(
      UUID session, LocalDate on, Short reps, String weight, Integer seconds, short setIndex) {
    return new SetEntry(
        EXERCISE,
        session,
        on,
        "WORKING",
        reps,
        weight == null ? null : new BigDecimal(weight),
        false,
        seconds,
        null,
        setIndex);
  }

  private SetEntry setWithDistance(UUID session, LocalDate on, String distanceKm) {
    return new SetEntry(
        EXERCISE,
        session,
        on,
        "WORKING",
        null,
        null,
        false,
        null,
        new BigDecimal(distanceKm),
        (short) 0);
  }

  private PersonalRecordResponse recordOfType(List<PersonalRecordResponse> items, RecordType type) {
    return items.stream().filter(r -> r.recordType() == type).findFirst().orElseThrow();
  }

  @Test
  void should_reportTheHeaviestSetWithItsProducingSet_when_askedForMaxWeight() {
    // given
    UUID session = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(session, LocalDate.of(2026, 8, 1), (short) 8, "60.00", null),
                set(session, LocalDate.of(2026, 8, 1), (short) 3, "90.00", null)));

    // when
    var items = service.records(USER, EXERCISE).items();

    // then
    PersonalRecordResponse best = recordOfType(items, RecordType.MAX_WEIGHT);
    assertThat(best.value()).isEqualByComparingTo("90.00");
    assertThat(best.producingSet().reps()).isEqualTo((short) 3);
    assertThat(best.exerciseName()).isEqualTo("Bench Press");
  }

  @Test
  void should_returnTheMeasurement_when_theBestEstimateComesFromASingle() {
    // given
    UUID session = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(List.of(set(session, LocalDate.of(2026, 8, 1), (short) 1, "100.00", null)));

    // when
    var items = service.records(USER, EXERCISE).items();

    // then — never 103.3
    assertThat(recordOfType(items, RecordType.EST_1RM).value()).isEqualByComparingTo("100.00");
  }

  @Test
  void should_omitTheRecord_when_noSetQualifiesForThatType() {
    // given — a lifted exercise has no duration
    UUID session = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(List.of(set(session, LocalDate.of(2026, 8, 1), (short) 8, "60.00", null)));

    // when
    var items = service.records(USER, EXERCISE).items();

    // then — absent, not present with a zero
    assertThat(items).noneMatch(r -> r.recordType() == RecordType.MAX_DURATION);
  }

  @Test
  void should_reportLongestDistance_when_setsCarryDistance() {
    // Given
    UUID session = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Treadmill"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                setWithDistance(session, LocalDate.of(2026, 8, 1), "2.5"),
                setWithDistance(session, LocalDate.of(2026, 8, 1), "10.0")));

    // When
    PersonalRecordResponse best =
        recordOfType(service.records(USER, EXERCISE).items(), RecordType.MAX_DISTANCE);

    // Then
    assertThat(best.value()).isEqualByComparingTo("10.0");
    assertThat(best.unit()).isEqualTo("km");
    assertThat(best.producingSet().distanceKm()).isEqualByComparingTo("10.0");
  }

  @Test
  void should_omitMaxDistance_when_setsCarryNoDistance() {
    // Given
    UUID session = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(List.of(set(session, LocalDate.of(2026, 8, 1), (short) 8, "60.00", null)));

    // When
    var items = service.records(USER, EXERCISE).items();

    // Then
    assertThat(items).noneMatch(record -> record.recordType() == RecordType.MAX_DISTANCE);
  }

  @Test
  void should_reportTheBestSessionWithoutAProducingSet_when_askedForMaxVolume() {
    // given — volume is the one aggregate record
    UUID light = UUID.randomUUID();
    UUID heavy = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(light, LocalDate.of(2026, 8, 1), (short) 5, "60.00", null),
                set(heavy, LocalDate.of(2026, 8, 8), (short) 10, "60.00", null)));

    // when
    PersonalRecordResponse best =
        recordOfType(service.records(USER, EXERCISE).items(), RecordType.MAX_VOLUME);

    // then
    assertThat(best.value()).isEqualByComparingTo("600.00");
    assertThat(best.sessionId()).isEqualTo(heavy);
    assertThat(best.producingSet()).isNull();
  }

  @Test
  void should_keepTheEarliestOccurrence_when_aRecordIsMatchedLater() {
    // given — a record is the first time you did it, even when the later match has a LOWER
    // setIndex: TopSetWeightMetric's HEAVIEST comparator tie-breaks weight -> reps -> setIndex
    // (lowest setIndex wins within its own tie-break), which is a different question from
    // chronology and must not be allowed to override the (performedOn, sessionId, setIndex)
    // pre-sort this service relies on.
    UUID first = UUID.randomUUID();
    UUID later = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(first, LocalDate.of(2026, 8, 1), (short) 3, "90.00", null, (short) 2),
                set(later, LocalDate.of(2026, 9, 1), (short) 3, "90.00", null, (short) 0)));

    // when
    PersonalRecordResponse best =
        recordOfType(service.records(USER, EXERCISE).items(), RecordType.MAX_WEIGHT);

    // then
    assertThat(best.achievedOn()).isEqualTo(LocalDate.of(2026, 8, 1));
    assertThat(best.sessionId()).isEqualTo(first);
  }

  /**
   * {@code maxReps} resolves to the earliest occurrence only because {@code Stream.max} is {@code
   * reduce(BinaryOperator.maxBy(cmp))}, which keeps the accumulated left element on a {@code 0}
   * comparison, over a list this service has already sorted chronologically. That is an unstated
   * JDK property, not an assertion anywhere in the code — this pins it as a contract.
   */
  @Test
  void should_keepTheEarliestOccurrence_when_maxRepsIsTied() {
    // given — two sessions on different dates carry the identical winning rep count
    UUID first = UUID.randomUUID();
    UUID later = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(first, LocalDate.of(2026, 8, 1), (short) 12, "60.00", null),
                set(later, LocalDate.of(2026, 9, 1), (short) 12, "60.00", null)));

    // when
    PersonalRecordResponse best =
        recordOfType(service.records(USER, EXERCISE).items(), RecordType.MAX_REPS);

    // then
    assertThat(best.achievedOn()).isEqualTo(LocalDate.of(2026, 8, 1));
    assertThat(best.sessionId()).isEqualTo(first);
  }

  /**
   * Same hazard as above, one layer down: {@link EstimatedOneRepMaxMetric#bestSet}'s {@code max}.
   */
  @Test
  void should_keepTheEarliestOccurrence_when_estimatedOneRepMaxIsTied() {
    // given — identical weight and reps on two dates produce the identical estimate
    UUID first = UUID.randomUUID();
    UUID later = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(first, LocalDate.of(2026, 8, 1), (short) 5, "100.00", null),
                set(later, LocalDate.of(2026, 9, 1), (short) 5, "100.00", null)));

    // when
    PersonalRecordResponse best =
        recordOfType(service.records(USER, EXERCISE).items(), RecordType.EST_1RM);

    // then
    assertThat(best.achievedOn()).isEqualTo(LocalDate.of(2026, 8, 1));
    assertThat(best.sessionId()).isEqualTo(first);
  }

  /** Same hazard, one layer down: {@link DurationMetric#longestSet}'s {@code max}. */
  @Test
  void should_keepTheEarliestOccurrence_when_maxDurationIsTied() {
    // given — two sessions on different dates hold the identical longest duration
    UUID first = UUID.randomUUID();
    UUID later = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Plank"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(first, LocalDate.of(2026, 8, 1), null, null, 60),
                set(later, LocalDate.of(2026, 9, 1), null, null, 60)));

    // when
    PersonalRecordResponse best =
        recordOfType(service.records(USER, EXERCISE).items(), RecordType.MAX_DURATION);

    // then
    assertThat(best.achievedOn()).isEqualTo(LocalDate.of(2026, 8, 1));
    assertThat(best.sessionId()).isEqualTo(first);
  }

  /** Same hazard as the other three, inside {@code maxVolume}'s own session-comparison loop. */
  @Test
  void should_keepTheEarliestOccurrence_when_maxVolumeIsTied() {
    // given — one identically-valued set per session, on two different dates
    UUID first = UUID.randomUUID();
    UUID later = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(first, LocalDate.of(2026, 8, 1), (short) 10, "60.00", null),
                set(later, LocalDate.of(2026, 9, 1), (short) 10, "60.00", null)));

    // when
    PersonalRecordResponse best =
        recordOfType(service.records(USER, EXERCISE).items(), RecordType.MAX_VOLUME);

    // then
    assertThat(best.achievedOn()).isEqualTo(LocalDate.of(2026, 8, 1));
    assertThat(best.sessionId()).isEqualTo(first);
  }

  @Test
  void should_returnNoItems_when_theCallerHasNoHistoryAtAll() {
    // given
    when(sessions.eligibleSets(USER, null, null, null)).thenReturn(List.of());

    // when / then
    assertThat(service.records(USER, null).items()).isEmpty();
  }

  @Test
  void should_omitAnExerciseEntirely_when_itsNameIsNotVisible() {
    // given — two exercises have eligible sets, but visibleNames resolves only one of them; the
    // other must not appear at all, not even as an empty entry, or a caller could learn a
    // stranger's exercise exists by reading their own records
    UUID hiddenExercise = UUID.randomUUID();
    UUID visibleSession = UUID.randomUUID();
    UUID hiddenSession = UUID.randomUUID();
    SetEntry visibleSet = set(visibleSession, LocalDate.of(2026, 8, 1), (short) 5, "60.00", null);
    SetEntry hiddenSet =
        new SetEntry(
            hiddenExercise,
            hiddenSession,
            LocalDate.of(2026, 8, 1),
            "WORKING",
            (short) 5,
            new BigDecimal("60.00"),
            false,
            null,
            null,
            (short) 0);
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, null, null, null)).thenReturn(List.of(visibleSet, hiddenSet));

    // when
    var items = service.records(USER, null).items();

    // then
    assertThat(items).isNotEmpty();
    assertThat(items).allMatch(r -> r.exerciseId().equals(EXERCISE));
    assertThat(items).noneMatch(r -> r.exerciseId().equals(hiddenExercise));
  }

  /**
   * Spec §9 requires personal-records to answer the same visibility contract {@link
   * ProgressionService#progression} already does: an unrecognised or foreign id is a 404, not an
   * empty list. Before this test's own fix, an id absent from {@code visibleNames} fell through to
   * {@code eligibleSets}, found no matching sets, and returned {@code items: []} —
   * indistinguishable from a real, trained exercise the caller simply has no records for yet.
   */
  @Test
  void should_throwResourceNotFound_when_theExerciseIdIsNotVisible() {
    // given
    UUID unknown = UUID.randomUUID();
    when(visibility.visibleNames(eq(USER), eq(List.of(unknown)))).thenReturn(Map.of());

    // when / then
    assertThatThrownBy(() -> service.records(USER, unknown))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("Exercise not found");
    verify(sessions, never()).eligibleSets(any(), any(), any(), any());
  }
}
