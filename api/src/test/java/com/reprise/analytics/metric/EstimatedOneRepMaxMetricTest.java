package com.reprise.analytics.metric;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.session.dto.response.SetEntry;

class EstimatedOneRepMaxMetricTest {

  private static final UUID EXERCISE = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();

  private final EstimatedOneRepMaxMetric metric = new EstimatedOneRepMaxMetric();

  private SetEntry set(Short reps, String weight) {
    return new SetEntry(
        EXERCISE,
        SESSION,
        LocalDate.of(2026, 8, 1),
        "WORKING",
        reps,
        new BigDecimal(weight),
        false,
        null,
        null,
        (short) 0);
  }

  @Test
  void should_returnTheMeasurement_when_theSetIsASingle() {
    // given — Epley would answer 103.3 for this set, a number the user can see is wrong
    List<SetEntry> sets = List.of(set((short) 1, "100.00"));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("100.00"));
  }

  @Test
  void should_applyEpley_when_repsAreBetweenTwoAndTwelve() {
    // given — 100 × 10 → 100 × (1 + 10/30) = 133.33
    List<SetEntry> sets = List.of(set((short) 10, "100.00"));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("133.33"));
  }

  @Test
  void should_admitTheSet_when_repsAreExactlyTwelve() {
    // given — the boundary is inclusive
    List<SetEntry> sets = List.of(set((short) 12, "100.00"));

    // when / then
    assertThat(metric.valueFor(sets)).isPresent();
  }

  @Test
  void should_refuseTheSet_when_repsAreThirteen() {
    // given — past 12 the estimators diverge by double digits and describe work capacity
    List<SetEntry> sets = List.of(set((short) 13, "100.00"));

    // when / then — declining to answer beats answering wrongly to one decimal place
    assertThat(metric.valueFor(sets)).isEmpty();
  }

  @Test
  void should_ignoreAHighRepSetWithoutLoweringTheEstimate_when_aValidSetExists() {
    // given
    List<SetEntry> sets = List.of(set((short) 20, "50.00"), set((short) 5, "100.00"));

    // when / then — 100 × (1 + 5/30) = 116.67
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("116.67"));
  }

  @Test
  void should_returnTheGreatestEstimate_when_severalSetsQualify() {
    // given — the heaviest set is not always the best estimate
    List<SetEntry> sets = List.of(set((short) 2, "100.00"), set((short) 10, "90.00"));

    // when / then — 106.67 versus 120.00
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("120.00"));
  }

  @Test
  void should_ignoreAWarmUp_when_itWouldWin() {
    // given
    List<SetEntry> sets =
        List.of(
            new SetEntry(
                EXERCISE,
                SESSION,
                LocalDate.of(2026, 8, 1),
                "WARMUP",
                (short) 10,
                new BigDecimal("200.00"),
                false,
                null,
                null,
                (short) 0),
            set((short) 5, "100.00"));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("116.67"));
  }

  @Test
  void should_returnEmpty_when_noSetCarriesBothWeightAndReps() {
    // given
    List<SetEntry> sets =
        List.of(
            new SetEntry(
                EXERCISE,
                SESSION,
                LocalDate.of(2026, 8, 1),
                "WORKING",
                null,
                new BigDecimal("100.00"),
                false,
                null,
                null,
                (short) 0));

    // when / then
    assertThat(metric.valueFor(sets)).isEmpty();
  }

  @Test
  void should_notDoubleAPerSideLoad_when_estimating() {
    // given — a per-side estimate is an estimate of the per-side load (spec R3, §6)
    List<SetEntry> sets =
        List.of(
            new SetEntry(
                EXERCISE,
                SESSION,
                LocalDate.of(2026, 8, 1),
                "WORKING",
                (short) 1,
                new BigDecimal("40.00"),
                true,
                null,
                null,
                (short) 0));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("40.00"));
  }

  @Test
  void should_reportItsOwnType() {
    assertThat(metric.type()).isEqualTo(com.reprise.analytics.MetricType.EST_ONE_REP_MAX);
  }
}
