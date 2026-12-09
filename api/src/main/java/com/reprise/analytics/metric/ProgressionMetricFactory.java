package com.reprise.analytics.metric;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.reprise.analytics.MetricType;

/**
 * Resolves the strategy for a {@link MetricType}. Spring injects every implementation; this indexes
 * them.
 *
 * <p><b>The index is validated at construction</b>, so a {@code MetricType} added without its
 * implementation fails the context at startup rather than a request at three in the morning. That
 * is the same "fails loudly" posture {@code CacheConfig} takes toward an undeclared cache name, and
 * it is why {@code forType} has no unreachable else-branch to test.
 */
@Component
public class ProgressionMetricFactory {

  private final Map<MetricType, ProgressionMetric> byType = new EnumMap<>(MetricType.class);

  public ProgressionMetricFactory(List<ProgressionMetric> metrics) {
    metrics.forEach(metric -> byType.put(metric.type(), metric));
    List<MetricType> missing =
        Arrays.stream(MetricType.values()).filter(type -> !byType.containsKey(type)).toList();
    if (!missing.isEmpty()) {
      throw new IllegalStateException("No ProgressionMetric implementation for: " + missing);
    }
  }

  public ProgressionMetric forType(MetricType type) {
    return byType.get(type);
  }
}
