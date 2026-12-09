package com.reprise.session.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One exercise set, with the exercise and session above it repeated, flattened for export.
 *
 * <p>Session-owned and consumed by {@code com.reprise.export} and {@code com.reprise.importer}, for
 * the reason {@link SetEntry} is: the reverse would give {@code session} a dependency on a feature
 * that reads it.
 *
 * <p>A session with no exercises, and an exercise with no sets, both still produce a row — the
 * exercise and set components are null there. Dropping them would make the export lossy in exactly
 * the case a round-trip test exists to catch.
 *
 * <p><b>Component order is load-bearing.</b> {@code ExportRowRepository.exportRows} binds its
 * native query's SELECT list into this record positionally, not by the query's own column aliases —
 * see that method's javadoc. A component inserted, removed or reordered here without the same
 * change to the SELECT list silently shifts every value after it into the wrong component.
 */
public record SessionExportRow(
    // session
    UUID sessionId,
    UUID routineId,
    LocalDate performedOn,
    String place,
    String status,
    Instant startedAt,
    Instant completedAt,
    Integer sessionDurationSeconds,
    Short perceivedEffort,
    String sessionNote,
    // session exercise
    UUID sessionExerciseId,
    Short orderIndex,
    UUID exerciseId,
    String exerciseName,
    String kind,
    Boolean bodyweight,
    UUID supersetGroup,
    String exerciseNote,
    Short targetSets,
    Short targetReps,
    String[] targetSetReps,
    BigDecimal targetWeightKg,
    Integer targetDurationSeconds,
    Short targetRestSeconds,
    // set
    UUID setId,
    Short setIndex,
    String setType,
    Short reps,
    String repsLabel,
    BigDecimal weightKg,
    Boolean perSide,
    Integer setDurationSeconds,
    BigDecimal distanceKm,
    Short rpm,
    BigDecimal rir,
    BigDecimal rpe,
    Short restSeconds,
    Boolean completed,
    String setNote) {}
