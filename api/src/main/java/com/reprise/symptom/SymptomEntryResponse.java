package com.reprise.symptom;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One decrypted symptom entry as the REST API returns it; absent fields are omitted (NON_NULL). */
public record SymptomEntryResponse(
    UUID id,
    LocalDate occurredOn,
    String bodyRegion,
    short severity,
    String description,
    UUID issueId,
    UUID relatedSessionId,
    UUID relatedExerciseId,
    String customExerciseName,
    Integer version,
    Instant updatedAt) {}
