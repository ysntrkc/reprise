package com.reprise.export.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Envelope metadata plus the measurement resource's flat row array. */
public record MeasurementExportEnvelope(
    int schemaVersion,
    Instant exportedAt,
    LocalDate from,
    LocalDate to,
    List<Map<String, String>> measurements) {

  public static final int CURRENT_SCHEMA_VERSION = 1;
}
