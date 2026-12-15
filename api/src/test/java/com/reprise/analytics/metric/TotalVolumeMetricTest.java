package com.reprise.analytics.metric;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.session.dto.response.SetEntry;

class TotalVolumeMetricTest {

  private static final UUID EXERCISE = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();

  private final TotalVolumeMetric metric = new TotalVolumeMetric();
  private final TopSetWeightMetric topSet = new TopSetWeightMetric();

  private SetEntry set(String type, Short reps, String weight, boolean perSide) {
    return new SetEntry(
        EXERCISE,
        SESSION,
        LocalDate.of(2026, 8, 1),
        type,
        reps,
        weight == null ? null : new BigDecimal(weight),
        perSide,
        null,
        null,
        (short) 0);
  }

  @Test
  void should_sumWeightTimesReps_when_setsAreOrdinary() {
    // given
    List<SetEntry> sets =
        List.of(
            set("WORKING", (short) 10, "60.00", false), set("WORKING", (short) 8, "70.00", false));

    // when / then — 600 + 560
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("1160.00"));
  }

  @Test
  void should_countAnAssistedSetAsZeroVolume_when_combinedWithAPositiveLoad() {
    // given
    List<SetEntry> sets =
        List.of(
            set("WORKING", (short) 8, "-20.00", false), set("WORKING", (short) 8, "40.00", false));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("320.00"));
  }

  @Test
  void should_returnZeroVolume_when_theOnlySetIsAssisted() {
    // given
    List<SetEntry> sets = List.of(set("WORKING", (short) 8, "-20.00", false));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("0"));
  }

  @Test
  void should_doubleAPerSideTermWhileTopSetDoesNot_when_bothReadTheSameSet() {
    // given — one fixture, two rules; an implementation cannot satisfy both by accident (spec R3)
    List<SetEntry> sets = List.of(set("WORKING", (short) 10, "40.00", true));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("800.00"));
    assertThat(topSet.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("40.00"));
  }

  @Test
  void should_ignoreAWarmUp_when_itCarriesWeightAndReps() {
    // given
    List<SetEntry> sets =
        List.of(
            set("WARMUP", (short) 10, "100.00", false), set("WORKING", (short) 10, "60.00", false));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("600.00"));
  }

  @Test
  void should_dropTheSetButKeepTheSession_when_oneSetHasNoReps() {
    // given — the 8/leg set cannot be counted; the session still has a volume (spec R4)
    List<SetEntry> sets =
        List.of(set("WORKING", null, "90.00", false), set("WORKING", (short) 10, "60.00", false));

    // when / then
    assertThat(metric.valueFor(sets))
        .hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo("600.00"));
  }

  @Test
  void should_returnEmpty_when_noSetHasBothWeightAndReps() {
    // given
    List<SetEntry> sets = List.of(set("WORKING", null, "90.00", false));

    // when / then — never a zero
    assertThat(metric.valueFor(sets)).isEmpty();
  }

  @Test
  void should_returnEmpty_when_thereAreNoSetsAtAll() {
    assertThat(metric.valueFor(List.of())).isEmpty();
  }

  @Test
  void should_reportItsOwnType() {
    assertThat(metric.type()).isEqualTo(com.reprise.analytics.MetricType.TOTAL_VOLUME);
  }
}
