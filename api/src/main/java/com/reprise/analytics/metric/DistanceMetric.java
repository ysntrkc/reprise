package com.reprise.analytics.metric;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.reprise.analytics.MetricType;
import com.reprise.session.dto.response.SetEntry;

/**
 * Distance covered in the session: the sum of its working sets' distances, in kilometres.
 *
 * <p>Asked of an exercise that carries no distance — a barbell press — this returns empty for every
 * session, and the series is empty rather than an error. That is the Liskov guarantee CLAUDE.md
 * states for this interface, and {@code DistanceMetricTest} asserts it rather than assuming it.
 *
 * <p>Pace and cadence are deliberately absent: this metric records distance only.
 */
@Component
public class DistanceMetric implements ProgressionMetric {

  @Override
  public MetricType type() {
    return MetricType.DISTANCE;
  }

  @Override
  public Optional<BigDecimal> valueFor(List<SetEntry> sessionSets) {
    List<SetEntry> covered = coveredSets(sessionSets);
    if (covered.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        covered.stream().map(SetEntry::distanceKm).reduce(BigDecimal.ZERO, BigDecimal::add));
  }

  /**
   * A record is one effort, so it uses the longest single covered set rather than a session sum.
   */
  public Optional<SetEntry> longestSet(List<SetEntry> sessionSets) {
    return coveredSets(sessionSets).stream().max(Comparator.comparing(SetEntry::distanceKm));
  }

  private List<SetEntry> coveredSets(List<SetEntry> sessionSets) {
    return sessionSets.stream()
        .filter(SetEligibility::isWorking)
        .filter(set -> set.distanceKm() != null)
        .toList();
  }
}
