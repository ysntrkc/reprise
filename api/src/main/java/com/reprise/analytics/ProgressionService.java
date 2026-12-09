package com.reprise.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.analytics.dto.response.ProgressionPoint;
import com.reprise.analytics.dto.response.ProgressionResponse;
import com.reprise.analytics.dto.response.Trend;
import com.reprise.analytics.metric.ProgressionMetric;
import com.reprise.analytics.metric.ProgressionMetricFactory;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SetEntry;

import lombok.RequiredArgsConstructor;

/**
 * Assembles one exercise's series: read every eligible set once, group into sessions, fold each
 * session with the chosen strategy.
 *
 * <p>Analytics never writes and never queries the session aggregate's tables — it reads through
 * {@link SessionReader}, which is what keeps {@code WorkoutSessionService} the only owner of those
 * rows.
 */
@Service
@RequiredArgsConstructor
public class ProgressionService {

  private static final int PERCENT_SCALE = 2;
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  private final SessionReader sessions;
  private final ExerciseVisibility visibility;
  private final ProgressionMetricFactory metrics;

  @Transactional(readOnly = true)
  public ProgressionResponse progression(
      UUID userId, UUID exerciseId, MetricType metricType, LocalDate from, LocalDate to) {
    String name =
        Optional.ofNullable(visibility.visibleNames(userId, List.of(exerciseId)).get(exerciseId))
            .orElseThrow(() -> new ResourceNotFoundException("Exercise not found"));
    ProgressionMetric metric = metrics.forType(metricType);
    List<ProgressionPoint> points =
        pointsFor(metric, sessions.eligibleSets(userId, exerciseId, from, to));
    return new ProgressionResponse(
        exerciseId, name, metricType, metricType.unit(), points, trendOf(points));
  }

  /** One point per session, oldest first — the query already returns the sets in that order. */
  private List<ProgressionPoint> pointsFor(ProgressionMetric metric, List<SetEntry> sets) {
    Map<UUID, List<SetEntry>> bySession =
        sets.stream()
            .collect(
                Collectors.groupingBy(
                    SetEntry::sessionId, LinkedHashMap::new, Collectors.toList()));
    List<ProgressionPoint> points = new ArrayList<>();
    BigDecimal previous = null;
    for (List<SetEntry> sessionSets : bySession.values()) {
      Optional<BigDecimal> value = metric.valueFor(sessionSets);
      if (value.isEmpty()) {
        continue;
      }
      SetEntry any = sessionSets.get(0);
      points.add(
          new ProgressionPoint(
              any.performedOn(),
              value.get(),
              any.sessionId(),
              percentChange(previous, value.get())));
      previous = value.get();
    }
    return points;
  }

  /**
   * Null on the first point, and null when the previous value was zero — an infinite percentage is
   * not a number this endpoint will print.
   */
  private BigDecimal percentChange(BigDecimal previous, BigDecimal current) {
    if (previous == null || previous.signum() == 0) {
      return null;
    }
    return current
        .subtract(previous)
        .multiply(HUNDRED)
        .divide(previous, PERCENT_SCALE, RoundingMode.HALF_UP);
  }

  /** Null below two points: a trend needs two points to be a trend. */
  private Trend trendOf(List<ProgressionPoint> points) {
    if (points.size() < 2) {
      return null;
    }
    BigDecimal first = points.get(0).value();
    BigDecimal last = points.get(points.size() - 1).value();
    BigDecimal change = last.subtract(first);
    return new Trend(directionOf(change), change, percentChange(first, last));
  }

  private String directionOf(BigDecimal change) {
    if (change.signum() > 0) {
      return "UP";
    }
    return change.signum() < 0 ? "DOWN" : "FLAT";
  }
}
