package com.reprise.analytics.metric;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.session.dto.response.SetEntry;

class DurationMetricTest {

  private static final UUID EXERCISE = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();

  private final DurationMetric metric = new DurationMetric();

  private SetEntry set(String type, Integer seconds) {
    return new SetEntry(
        EXERCISE,
        SESSION,
        LocalDate.of(2026, 8, 1),
        type,
        null,
        null,
        false,
        seconds,
        null,
        (short) 0);
  }

  @Test
  void should_sumEveryWorkingSet_when_severalAreHeld() {
    // given
    List<SetEntry> sets = List.of(set("WORKING", 60), set("WORKING", 45));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("105"));
  }

  @Test
  void should_ignoreAWarmUp_when_itIsTimed() {
    // given
    List<SetEntry> sets = List.of(set("WARMUP", 300), set("WORKING", 60));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("60"));
  }

  @Test
  void should_returnEmptyRatherThanThrow_when_theExerciseIsLifted() {
    // given — a barbell press has no duration; the Liskov claim, asserted (spec §4)
    List<SetEntry> sets =
        List.of(
            new SetEntry(
                EXERCISE,
                SESSION,
                LocalDate.of(2026, 8, 1),
                "WORKING",
                (short) 8,
                new BigDecimal("80.00"),
                false,
                null,
                null,
                (short) 0));

    // when / then
    assertThat(metric.valueFor(sets)).isEmpty();
  }

  @Test
  void should_returnEmpty_when_thereAreNoSetsAtAll() {
    assertThat(metric.valueFor(List.of())).isEmpty();
  }

  @Test
  void should_returnTheLongestSingleSet_when_recordsAskForIt() {
    // given
    List<SetEntry> sets = List.of(set("WORKING", 60), set("WORKING", 90), set("WORKING", 45));

    // when / then
    assertThat(metric.longestSet(sets))
        .hasValueSatisfying(s -> assertThat(s.durationSeconds()).isEqualTo(90));
  }

  @Test
  void should_reportItsOwnType() {
    assertThat(metric.type()).isEqualTo(com.reprise.analytics.MetricType.DURATION);
  }
}
