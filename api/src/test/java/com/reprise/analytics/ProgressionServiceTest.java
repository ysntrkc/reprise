package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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

import com.reprise.analytics.metric.ProgressionMetricFactory;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SetEntry;

@ExtendWith(MockitoExtension.class)
class ProgressionServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID EXERCISE = UUID.randomUUID();

  @Mock private SessionReader sessions;
  @Mock private ExerciseVisibility visibility;

  private ProgressionService service;

  @BeforeEach
  void setUp() {
    service =
        new ProgressionService(
            sessions,
            visibility,
            new ProgressionMetricFactory(
                List.of(
                    new com.reprise.analytics.metric.TopSetWeightMetric(),
                    new com.reprise.analytics.metric.TotalVolumeMetric(),
                    new com.reprise.analytics.metric.EstimatedOneRepMaxMetric(),
                    new com.reprise.analytics.metric.DurationMetric(),
                    new com.reprise.analytics.metric.DistanceMetric())));
  }

  private SetEntry set(UUID session, LocalDate on, String weight) {
    return new SetEntry(
        EXERCISE,
        session,
        on,
        "WORKING",
        (short) 8,
        new BigDecimal(weight),
        false,
        null,
        null,
        (short) 0);
  }

  @Test
  void should_returnOnePointPerSession_when_twoSessionsShareADate() {
    // given — two sessions in one day is an ordinary week
    UUID first = UUID.fromString("018f5b10-0000-7000-8000-00000000000a");
    UUID second = UUID.fromString("018f5b10-0000-7000-8000-00000000000b");
    LocalDate day = LocalDate.of(2026, 8, 1);
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(List.of(set(first, day, "60.00"), set(second, day, "70.00")));

    // when
    var response = service.progression(USER, EXERCISE, MetricType.TOP_SET_WEIGHT, null, null);

    // then — two points sharing one date, ordered as the query returned them
    assertThat(response.points()).hasSize(2);
    assertThat(response.points().get(0).sessionId()).isEqualTo(first);
    assertThat(response.points().get(1).sessionId()).isEqualTo(second);
    assertThat(response.points().get(0).date()).isEqualTo(day);
    assertThat(response.points().get(1).date()).isEqualTo(day);
  }

  @Test
  void should_omitChangePercentOnTheFirstPoint_when_aSeriesHasSeveral() {
    // given
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(UUID.randomUUID(), LocalDate.of(2026, 8, 1), "100.00"),
                set(UUID.randomUUID(), LocalDate.of(2026, 8, 8), "110.00")));

    // when
    var response = service.progression(USER, EXERCISE, MetricType.TOP_SET_WEIGHT, null, null);

    // then
    assertThat(response.points().get(0).changePercent()).isNull();
    assertThat(response.points().get(1).changePercent()).isEqualByComparingTo("10.00");
  }

  @Test
  void should_omitChangePercent_when_thePreviousValueWasZero() {
    // given — TOTAL_VOLUME of a 0 kg first session: an infinite percentage is not a number this
    // endpoint prints, and this is distinct from the first-point rule tested above.
    SetEntry zeroVolume =
        new SetEntry(
            EXERCISE,
            UUID.randomUUID(),
            LocalDate.of(2026, 8, 1),
            "WORKING",
            (short) 8,
            new BigDecimal("0.00"),
            false,
            null,
            null,
            (short) 0);
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(List.of(zeroVolume, set(UUID.randomUUID(), LocalDate.of(2026, 8, 8), "50.00")));

    // when
    var response = service.progression(USER, EXERCISE, MetricType.TOTAL_VOLUME, null, null);

    // then
    assertThat(response.points().get(0).value()).isEqualByComparingTo("0.00");
    assertThat(response.points().get(1).changePercent()).isNull();
  }

  @Test
  void should_reportAnUpwardTrend_when_theLastPointExceedsTheFirst() {
    // given
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(
            List.of(
                set(UUID.randomUUID(), LocalDate.of(2026, 8, 1), "100.00"),
                set(UUID.randomUUID(), LocalDate.of(2026, 8, 8), "120.00")));

    // when
    var response = service.progression(USER, EXERCISE, MetricType.TOP_SET_WEIGHT, null, null);

    // then
    assertThat(response.trend().direction()).isEqualTo("UP");
    assertThat(response.trend().totalChange()).isEqualByComparingTo("20.00");
    assertThat(response.trend().totalChangePercent()).isEqualByComparingTo("20.00");
  }

  @Test
  void should_returnANullTrend_when_thereIsOnlyOnePoint() {
    // given
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(List.of(set(UUID.randomUUID(), LocalDate.of(2026, 8, 1), "100.00")));

    // when
    var response = service.progression(USER, EXERCISE, MetricType.TOP_SET_WEIGHT, null, null);

    // then — a trend needs two points to be a trend
    assertThat(response.trend()).isNull();
  }

  @Test
  void should_returnAnEmptySeriesRatherThanFail_when_theExerciseHasNoHistory() {
    // given — visible, but never logged. Different from "not visible", and must read differently.
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null)).thenReturn(List.of());

    // when
    var response = service.progression(USER, EXERCISE, MetricType.TOP_SET_WEIGHT, null, null);

    // then
    assertThat(response.points()).isEmpty();
    assertThat(response.trend()).isNull();
    assertThat(response.exerciseName()).isEqualTo("Bench Press");
  }

  @Test
  void should_returnAnEmptySeries_when_theMetricCannotBeComputedForTheExercise() {
    // given — DURATION of a barbell press. The Liskov guarantee, at service level.
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of(EXERCISE, "Bench Press"));
    when(sessions.eligibleSets(USER, EXERCISE, null, null))
        .thenReturn(List.of(set(UUID.randomUUID(), LocalDate.of(2026, 8, 1), "100.00")));

    // when
    var response = service.progression(USER, EXERCISE, MetricType.DURATION, null, null);

    // then
    assertThat(response.points()).isEmpty();
  }

  @Test
  void should_throwNotFound_when_theExerciseIsNotVisibleToTheCaller() {
    // given
    when(visibility.visibleNames(eq(USER), any())).thenReturn(Map.of());

    // when / then — never a 403, which would confirm the row exists
    assertThatThrownBy(
            () -> service.progression(USER, EXERCISE, MetricType.TOP_SET_WEIGHT, null, null))
        .isInstanceOf(com.reprise.exception.ResourceNotFoundException.class);
  }
}
