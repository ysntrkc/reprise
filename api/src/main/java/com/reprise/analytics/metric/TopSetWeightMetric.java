package com.reprise.analytics.metric;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.reprise.analytics.MetricType;
import com.reprise.session.dto.response.SetEntry;

/**
 * The heaviest working set of the session, by the weight as stored.
 *
 * <p><b>{@code perSide} does not double here.</b> A lifter who pressed the 40s recognises 40, and
 * doubling on display would report 80 for a set the user entered as 40 — the failure {@code
 * LastValuesReader} names. Only {@code TotalVolumeMetric} doubles (spec R3).
 *
 * <p>A set with no {@code reps} still competes: this metric needs only a weight, and dropping such
 * a set would hide the session's best lift because its rep count was written as {@code 8/leg}.
 *
 * <p>The tie-break — weight, then the higher {@code reps}, then the lowest {@code setIndex} — is
 * lifted from {@code LastValuesReader}'s existing {@code topSet} rule rather than invented, so that
 * "my top set" means one thing across the product.
 *
 * <p>Public, along with its helper, so that {@code PersonalRecordService} in the parent package can
 * reuse the winning set rather than recomputing it.
 */
@Component
public class TopSetWeightMetric implements ProgressionMetric {

  private static final Comparator<SetEntry> HEAVIEST =
      Comparator.comparing(SetEntry::weightKg)
          .thenComparing(s -> s.reps() == null ? Short.MIN_VALUE : s.reps())
          .thenComparing(SetEntry::setIndex, Comparator.reverseOrder());

  @Override
  public MetricType type() {
    return MetricType.TOP_SET_WEIGHT;
  }

  @Override
  public Optional<BigDecimal> valueFor(List<SetEntry> sessionSets) {
    return topSet(sessionSets).map(SetEntry::weightKg);
  }

  /** The winning set itself, which personal records need in order to report what produced them. */
  public Optional<SetEntry> topSet(List<SetEntry> sessionSets) {
    return sessionSets.stream()
        .filter(SetEligibility::isWorking)
        .filter(s -> s.weightKg() != null)
        .max(HEAVIEST);
  }
}
