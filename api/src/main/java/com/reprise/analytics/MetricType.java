package com.reprise.analytics;

/**
 * The five progression metrics, and the unit each reports.
 *
 * <p>Deliberately a different vocabulary from {@code RecordType}: these are per-session series,
 * those are all-time bests, and {@code MAX_REPS} has no metric while {@code TOP_SET_WEIGHT} has no
 * record. Two axes, not one spelled twice — do not unify them.
 */
public enum MetricType {
  TOP_SET_WEIGHT("kg"),
  EST_ONE_REP_MAX("kg"),
  TOTAL_VOLUME("kg"),
  DURATION("s"),
  DISTANCE("km");

  private final String unit;

  MetricType(String unit) {
    this.unit = unit;
  }

  public String unit() {
    return unit;
  }
}
