package com.reprise.analytics.metric;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.reprise.analytics.MetricType;
import com.reprise.session.dto.response.SetEntry;

/**
 * Volume load for the session: the sum of weight × reps over its working sets. A load of zero or
 * less contributes zero.
 *
 * <p><b>The one metric that doubles a per-side load.</b> Volume is an aggregate of work moved,
 * where doubling is unambiguously correct; top-set weight is an identity, where it is not (spec
 * R3).
 *
 * <p>A set with no numeric {@code reps} is dropped without dropping the session — another set may
 * still carry it. A session where no set has both a weight and a rep count yields empty, never
 * zero: "no volume recorded" and "zero volume" are different claims.
 *
 * <p>Arithmetic stays in {@link BigDecimal} end to end. This is the multiplication where a {@code
 * double} would first show, and a load that reads back as 29.000001 is a defect in a training log.
 *
 * <p>Public because it is injected by type as a constructor argument of {@code
 * PersonalRecordService} — unlike its siblings, it has no public helper of its own; {@code
 * PersonalRecordService.maxVolume} calls only the interface method {@link #valueFor}.
 */
@Component
public class TotalVolumeMetric implements ProgressionMetric {

  private static final BigDecimal PER_SIDE_FACTOR = BigDecimal.valueOf(2);

  @Override
  public MetricType type() {
    return MetricType.TOTAL_VOLUME;
  }

  @Override
  public Optional<BigDecimal> valueFor(List<SetEntry> sessionSets) {
    List<SetEntry> counted =
        sessionSets.stream()
            .filter(SetEligibility::isWorking)
            .filter(s -> s.weightKg() != null && s.reps() != null)
            .toList();
    if (counted.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        counted.stream().map(this::volumeOf).reduce(BigDecimal.ZERO, BigDecimal::add));
  }

  private BigDecimal volumeOf(SetEntry set) {
    BigDecimal load = set.weightKg().max(BigDecimal.ZERO);
    BigDecimal effectiveLoad = set.perSide() ? load.multiply(PER_SIDE_FACTOR) : load;
    return effectiveLoad.multiply(BigDecimal.valueOf(set.reps()));
  }
}
