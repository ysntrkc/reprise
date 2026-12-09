package com.reprise.analytics.metric;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.reprise.analytics.MetricType;
import com.reprise.session.dto.response.SetEntry;

/**
 * Time under load for the session: the sum of its working sets' durations, in seconds.
 *
 * <p>Asked of an exercise that carries no durations — a barbell press — this returns empty for
 * every session, and the series is empty rather than an error. That is the Liskov guarantee
 * CLAUDE.md states for this interface, and {@code DurationMetricTest} asserts it rather than
 * assuming it.
 *
 * <p>Public, along with its helper, so that {@code PersonalRecordService} in the parent package can
 * reuse the producing set rather than recomputing it.
 */
@Component
public class DurationMetric implements ProgressionMetric {

  @Override
  public MetricType type() {
    return MetricType.DURATION;
  }

  @Override
  public Optional<BigDecimal> valueFor(List<SetEntry> sessionSets) {
    List<SetEntry> timed = timedSets(sessionSets);
    if (timed.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        timed.stream()
            .map(s -> BigDecimal.valueOf(s.durationSeconds()))
            .reduce(BigDecimal.ZERO, BigDecimal::add));
  }

  /**
   * The longest single held set. Personal records use this rather than the session sum: a record is
   * one best effort, and adding three separate planks together records nothing anyone did.
   */
  public Optional<SetEntry> longestSet(List<SetEntry> sessionSets) {
    return timedSets(sessionSets).stream().max(Comparator.comparingInt(SetEntry::durationSeconds));
  }

  private List<SetEntry> timedSets(List<SetEntry> sessionSets) {
    return sessionSets.stream()
        .filter(SetEligibility::isWorking)
        .filter(s -> s.durationSeconds() != null)
        .toList();
  }
}
