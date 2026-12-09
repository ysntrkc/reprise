package com.reprise.symptom;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/**
 * {@code POST /api/v1/symptoms}. Only the presence checks live here; every other rule (dates up to
 * today in UTC+14, the 29 body regions, severity 0–10, text lengths, exercise exclusivity) is
 * {@link SymptomValidation}'s, the same rules the sync push applies. No {@code clientUpdatedAt}:
 * the row is new, so the server's clock stamps it (spec R2).
 */
public record CreateSymptomEntryRequest(
    @NotNull UUID id,
    @NotNull LocalDate occurredOn,
    @NotNull String bodyRegion,
    @NotNull Short severity,
    String description,
    UUID issueId,
    UUID relatedSessionId,
    UUID relatedExerciseId,
    String customExerciseName) {

  SymptomEntryPayload toPayload() {
    return new SymptomEntryPayload(
        id,
        occurredOn,
        bodyRegion,
        severity,
        description,
        relatedSessionId,
        relatedExerciseId,
        customExerciseName,
        issueId,
        null,
        null,
        null,
        null);
  }
}
