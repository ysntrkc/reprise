package com.reprise.analytics.metric;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.session.dto.response.SetEntry;

class TopSetWeightMetricTest {

  private static final UUID EXERCISE = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();

  private final TopSetWeightMetric metric = new TopSetWeightMetric();

  private SetEntry set(String type, Short reps, String weight, short index) {
    return new SetEntry(
        EXERCISE,
        SESSION,
        LocalDate.of(2026, 8, 1),
        type,
        reps,
        weight == null ? null : new BigDecimal(weight),
        false,
        null,
        null,
        index);
  }

  @Test
  void should_returnTheHeaviestWorkingSet_when_severalAreLogged() {
    // given
    List<SetEntry> sets =
        List.of(
            set("WORKING", (short) 10, "60.00", (short) 0),
            set("WORKING", (short) 8, "80.00", (short) 1),
            set("WORKING", (short) 6, "70.00", (short) 2));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("80.00"));
  }

  @Test
  void should_ignoreAWarmUp_when_itIsTheHeaviestSet() {
    // given
    List<SetEntry> sets =
        List.of(
            set("WARMUP", (short) 5, "100.00", (short) 0),
            set("WORKING", (short) 8, "80.00", (short) 1));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("80.00"));
  }

  @Test
  void should_keepASetWithNoReps_when_itIsTheHeaviest() {
    // given — an 8/leg set carries a label, not a number, and still competes on weight (spec R4)
    List<SetEntry> sets =
        List.of(
            set("WORKING", (short) 8, "60.00", (short) 0),
            set("WORKING", null, "90.00", (short) 1));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("90.00"));
  }

  @Test
  void should_breakATieOnReps_when_twoSetsShareTheTopWeight() {
    // given
    List<SetEntry> sets =
        List.of(
            set("WORKING", (short) 6, "80.00", (short) 0),
            set("WORKING", (short) 10, "80.00", (short) 1));

    // when — the value is the same either way; the tie-break is asserted by Task 10's producing set
    // then
    assertThat(metric.topSet(sets))
        .hasValueSatisfying(s -> assertThat(s.reps()).isEqualTo((short) 10));
  }

  @Test
  void should_breakATieOnSetIndex_when_weightAndRepsBothMatch() {
    // given
    List<SetEntry> sets =
        List.of(
            set("WORKING", (short) 8, "80.00", (short) 3),
            set("WORKING", (short) 8, "80.00", (short) 1));

    // when / then
    assertThat(metric.topSet(sets))
        .hasValueSatisfying(s -> assertThat(s.setIndex()).isEqualTo((short) 1));
  }

  @Test
  void should_returnEmpty_when_noSetCarriesAWeight() {
    // given — a cardio or hold exercise, which must not fabricate a zero
    List<SetEntry> sets = List.of(set("WORKING", (short) 8, null, (short) 0));

    // when / then
    assertThat(metric.valueFor(sets)).isEmpty();
  }

  @Test
  void should_returnEmpty_when_thereAreNoSetsAtAll() {
    // given / when / then
    assertThat(metric.valueFor(List.of())).isEmpty();
  }

  @Test
  void should_reportItsOwnType() {
    assertThat(metric.type()).isEqualTo(com.reprise.analytics.MetricType.TOP_SET_WEIGHT);
  }
}
