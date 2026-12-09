package com.reprise.symptom;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One decrypted symptom issue as the REST API returns it; absent fields are omitted (NON_NULL). */
public record SymptomIssueResponse(
    UUID id,
    String title,
    String bodyRegion,
    LocalDate openedOn,
    LocalDate resolvedOn,
    Integer version,
    Instant updatedAt) {}
