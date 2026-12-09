package com.reprise.symptom;

import java.time.LocalDate;
import java.util.UUID;

/**
 * One decrypted symptom entry projected for export.
 *
 * <p>Component order matches the canonical DTO and CSV column layout.
 */
public record SymptomExportEntry(
    UUID id,
    LocalDate occurredOn,
    String bodyRegion,
    short severity,
    String description,
    UUID issueId,
    UUID relatedSessionId,
    UUID relatedExerciseId,
    String customExerciseName) {}
