package com.reprise.export.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Envelope metadata plus the symptom resource's flat row array. */
public record SymptomExportEnvelope(
    int schemaVersion,
    Instant exportedAt,
    LocalDate from,
    LocalDate to,
    List<Map<String, String>> symptoms) {

  public static final int CURRENT_SCHEMA_VERSION = 1;
}
