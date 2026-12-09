package com.reprise.export;

import java.time.LocalDate;
import java.util.UUID;

/** One projected symptom row for export and report generation. */
public record SymptomExportRow(
    LocalDate occurredOn,
    String bodyRegion,
    short severity,
    String description,
    String issueTitle,
    String issueBodyRegion,
    String issueStatus,
    LocalDate issueOpenedOn,
    LocalDate issueResolvedOn,
    LocalDate sessionPerformedOn,
    String exerciseName,
    UUID relatedSessionId,
    UUID relatedExerciseId,
    String customExerciseName,
    UUID issueId) {}
