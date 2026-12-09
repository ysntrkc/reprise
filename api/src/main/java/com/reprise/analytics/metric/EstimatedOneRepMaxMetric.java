package com.reprise.analytics.metric;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.reprise.analytics.MetricType;
import com.reprise.session.dto.response.SetEntry;

/**
 * An estimated one-rep maximum, with the three limits that stop it printing fiction.
 *
 * <p><b>Refuse above twelve reps.</b> Submaximal estimators agree closely at low reps and diverge
 * by double digits as reps rise; past that point the number describes work capacity rather than
 * maximal strength. Such a set is ineligible — it does not lower the estimate, it simply does not
 * vote.
 *
 * <p><b>At one rep, return the measurement.</b> A single is not an estimate. Epley would report a
 * 100 kg single as 103.3 kg, which the user can see is wrong, and which would cost the whole
 * feature its credibility.
 *
 * <p>The formula is Epley — {@code weight × (1 + reps / 30)} — for two to twelve reps. The choice
 * of formula matters far less than the two refusals bracketing it.
 *
 * <p>{@code perSide} does not double: a per-side estimate estimates the per-side load.
 *
 * <p>Public, along with its helper, so that {@code PersonalRecordService} in the parent package can
 * reuse the producing set rather than recomputing it.
 */
@Component
public class EstimatedOneRepMaxMetric implements ProgressionMetric {

  /** Above this many reps the estimate is refused rather than reported. */
  public static final short MAX_ESTIMABLE_REPS = 12;

  private static final BigDecimal EPLEY_DIVISOR = BigDecimal.valueOf(30);
  private static final int SCALE = 2;

  @Override
  public MetricType type() {
    return MetricType.EST_ONE_REP_MAX;
  }

  @Override
  public Optional<BigDecimal> valueFor(List<SetEntry> sessionSets) {
    return bestSet(sessionSets).map(EstimatedOneRepMaxMetric::estimate);
  }

  /** The set producing the greatest estimate, which personal records report alongside the value. */
  public Optional<SetEntry> bestSet(List<SetEntry> sessionSets) {
    return sessionSets.stream()
        .filter(SetEligibility::isWorking)
        .filter(EstimatedOneRepMaxMetric::isEstimable)
        .max(Comparator.comparing(EstimatedOneRepMaxMetric::estimate));
  }

  private static boolean isEstimable(SetEntry set) {
    return set.weightKg() != null
        && set.reps() != null
        && set.reps() >= 1
        && set.reps() <= MAX_ESTIMABLE_REPS;
  }

  private static BigDecimal estimate(SetEntry set) {
    if (set.reps() == 1) {
      return set.weightKg().setScale(SCALE, RoundingMode.HALF_UP);
    }
    BigDecimal factor =
        BigDecimal.ONE.add(
            BigDecimal.valueOf(set.reps()).divide(EPLEY_DIVISOR, 10, RoundingMode.HALF_UP));
    return set.weightKg().multiply(factor).setScale(SCALE, RoundingMode.HALF_UP);
  }
}
