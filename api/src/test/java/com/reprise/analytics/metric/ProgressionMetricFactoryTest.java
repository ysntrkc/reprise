package com.reprise.analytics.metric;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.analytics.MetricType;

class ProgressionMetricFactoryTest {

  private final List<ProgressionMetric> all =
      List.of(
          new TopSetWeightMetric(),
          new TotalVolumeMetric(),
          new EstimatedOneRepMaxMetric(),
          new DurationMetric(),
          new DistanceMetric());

  @Test
  void should_resolveEveryMetricType_when_allImplementationsArePresent() {
    // given
    ProgressionMetricFactory factory = new ProgressionMetricFactory(all);

    // when / then
    for (MetricType type : MetricType.values()) {
      assertThat(factory.forType(type).type()).isEqualTo(type);
    }
  }

  @Test
  void should_refuseToStart_when_aMetricTypeHasNoImplementation() {
    // given — a missing strategy must fail the context, not a request at three in the morning
    List<ProgressionMetric> incomplete = List.of(new TopSetWeightMetric());

    // when / then
    assertThatThrownBy(() -> new ProgressionMetricFactory(incomplete))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("EST_ONE_REP_MAX");
  }
}
