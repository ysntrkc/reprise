package com.reprise.symptom;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A symptom as the change feed carries it, in both directions (spec §4.2).
 *
 * <p>{@code clientUpdatedAt} is the stamp of the write this copy holds, as the device that made it
 * sent it; null for a row no device has written. It is here for one reader: a device whose push was
 * applied and whose answer was lost meets this copy in a {@code VERSION_MISMATCH}, and the stamp is
 * how it tells its own earlier write from somebody else's edit.
 */
public record SymptomEntryPayload(
    UUID id,
    LocalDate occurredOn,
    String bodyRegion,
    Short severity,
    String description,
    UUID relatedSessionId,
    UUID relatedExerciseId,
    String customExerciseName,
    UUID issueId,
    Integer version,
    Instant updatedAt,
    Instant deletedAt,
    Instant clientUpdatedAt) {}
