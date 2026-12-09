package com.reprise.analytics.metric;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.reprise.analytics.MetricType;
import com.reprise.session.dto.response.SetEntry;

/**
 * One way of reducing a single session's sets to a single number.
 *
 * <p>A pure function: no implementation queries, caches, or reads a clock. Ownership, liveness and
 * completion are already guaranteed by the query that produced the argument.
 *
 * <p><b>Liskov, as CLAUDE.md states it:</b> every implementation returns the same shape for any
 * exercise, and none throws where another returns. A metric that cannot be computed for the sets it
 * was given answers {@link Optional#empty()} — asking {@code DURATION} of a barbell press yields an
 * empty series, never an error and never a fabricated zero.
 */
public interface ProgressionMetric {

  MetricType type();

  /**
   * The value for one session, or empty when this session contributes no point at all.
   *
   * @param sessionSets every eligible set of one exercise in one session, warm-ups included —
   *     filtering them is each implementation's own job, via {@link SetEligibility}
   */
  Optional<BigDecimal> valueFor(List<SetEntry> sessionSets);
}
