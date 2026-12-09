package com.reprise.export;

import java.util.List;
import java.util.Locale;

import com.reprise.exception.InvalidRequestException;

/**
 * Which columns a profile emits. This is the only place that decides -- a writer asks and encodes
 * what it is given.
 */
public enum ExportProfile {
  /** Every column. The default, so that an export kept as a copy is never quietly lossy. */
  FULL(List.of(ExportColumn.values())),

  /**
   * The fourteen a person reads in a spreadsheet. Carries no ids and no targets, so a file in this
   * shape is imported as new records rather than upserted.
   */
  SUMMARY(
      List.of(
          ExportColumn.PERFORMED_ON,
          ExportColumn.PLACE,
          ExportColumn.EXERCISE_NAME,
          ExportColumn.SET_INDEX,
          ExportColumn.SET_TYPE,
          ExportColumn.REPS,
          ExportColumn.WEIGHT_KG,
          ExportColumn.PER_SIDE,
          ExportColumn.RIR,
          ExportColumn.RPE,
          ExportColumn.SET_DURATION_SECONDS,
          ExportColumn.DISTANCE_KM,
          ExportColumn.IS_COMPLETED,
          ExportColumn.SESSION_NOTE));

  /** The {@code profile} parameter as the OpenAPI document publishes it. */
  public static final String DESCRIPTION =
      "FULL (every column; used when absent) or SUMMARY (the readable subset), in any letter case."
          + " Any other value, or any profile with format PDF, is refused with 400.";

  private final List<ExportColumn> columns;

  ExportProfile(List<ExportColumn> columns) {
    this.columns = columns;
  }

  public List<ExportColumn> columns() {
    return columns;
  }

  public static ExportProfile from(String value) {
    if (value == null || value.isBlank()) {
      return FULL;
    }
    try {
      return valueOf(value.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("profile must be FULL or SUMMARY");
    }
  }
}
