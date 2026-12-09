package com.reprise.analytics;

/**
 * The six personal-record types. V18 dropped the stored table that V6 introduced; records are now
 * derived on read.
 *
 * <p>Deliberately a different vocabulary from {@link MetricType}: {@code MAX_REPS} has no metric
 * and {@code TOP_SET_WEIGHT} has no record, because a per-session series and an all-time best are
 * different questions. Two axes, not one spelled twice — do not unify them.
 */
public enum RecordType {
  MAX_WEIGHT("kg"),
  MAX_REPS("reps"),
  MAX_VOLUME("kg"),
  EST_1RM("kg"),
  MAX_DURATION("s"),
  MAX_DISTANCE("km");

  private final String unit;

  RecordType(String unit) {
    this.unit = unit;
  }

  public String unit() {
    return unit;
  }
}
