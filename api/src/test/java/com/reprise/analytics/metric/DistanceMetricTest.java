package com.reprise.analytics.metric;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.session.dto.response.SetEntry;

class DistanceMetricTest {

  private static final UUID EXERCISE = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();

  private final DistanceMetric metric = new DistanceMetric();

  private SetEntry set(String type, String distanceKm) {
    return new SetEntry(
        EXERCISE,
        SESSION,
        LocalDate.of(2026, 8, 1),
        type,
        null,
        null,
        false,
        null,
        distanceKm == null ? null : new BigDecimal(distanceKm),
        (short) 0);
  }

  @Test
  void should_sumEveryWorkingSet_when_severalCarryDistance() {
    // Given
    List<SetEntry> sets = List.of(set("WORKING", "2.5"), set("WORKING", "3.0"));

    // When / Then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(value -> assertThat(value).isEqualByComparingTo("5.5"));
  }

  @Test
  void should_ignoreAWarmUp_when_itCarriesDistance() {
    // Given
    List<SetEntry> sets = List.of(set("WARMUP", "5.0"), set("WORKING", "2.5"));

    // When / Then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(value -> assertThat(value).isEqualByComparingTo("2.5"));
  }

  @Test
  void should_returnEmptyRatherThanThrow_when_theExerciseIsLifted() {
    // Given
    List<SetEntry> sets = List.of(set("WORKING", null));

    // When / Then
    assertThat(metric.valueFor(sets)).isEmpty();
  }

  @Test
  void should_returnTheLongestSingleSet_when_recordsAskForIt() {
    // Given
    List<SetEntry> sets = List.of(set("WORKING", "2.5"), set("WORKING", "10.0"));

    // When / Then
    assertThat(metric.longestSet(sets))
        .hasValueSatisfying(set -> assertThat(set.distanceKm()).isEqualByComparingTo("10.0"));
  }

  @Test
  void should_reportItsOwnType() {
    assertThat(metric.type()).isEqualTo(com.reprise.analytics.MetricType.DISTANCE);
  }
}
