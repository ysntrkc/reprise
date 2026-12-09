package com.reprise.export.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The JSON export's outer object. {@code schemaVersion} exists so a later field change is detected
 * rather than silently mis-parsed; CSV's counterpart is its header row.
 *
 * <p>{@code from} and {@code to} are the earliest and latest {@code performedOn} actually present
 * in {@code sessions} (null when there are none) -- the bounds of the data in this file, not the
 * request that produced it. {@link com.reprise.export.writer.SessionJsonRenderer} receives only
 * already-filtered rows, so the envelope can describe only what it was handed.
 */
public record ExportEnvelope(
    int schemaVersion,
    String profile,
    Instant exportedAt,
    LocalDate from,
    LocalDate to,
    List<Map<String, Object>> sessions) {

  public static final int CURRENT_SCHEMA_VERSION = 1;
}
