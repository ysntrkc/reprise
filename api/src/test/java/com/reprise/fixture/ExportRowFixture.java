package com.reprise.fixture;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.reprise.session.dto.response.SessionExportRow;

/**
 * Export rows for the import tests. One home, because a row literal is 39 components wide and two
 * copies of it would drift apart the moment a component is added.
 */
public final class ExportRowFixture {

  private ExportRowFixture() {}

  /** Every component populated, so a parse that loses one is visible. */
  public static SessionExportRow fullRow(String note) {
    return new SessionExportRow(
        UUID.fromString("018f0000-0000-7000-8000-000000000001"),
        UUID.fromString("018f0000-0000-7000-8000-000000000002"),
        LocalDate.parse("2026-06-01"),
        "Home gym",
        "COMPLETED",
        Instant.parse("2026-06-01T08:00:00Z"),
        Instant.parse("2026-06-01T09:05:00Z"),
        3900,
        (short) 7,
        note,
        UUID.fromString("018f0000-0000-7000-8000-000000000003"),
        (short) 1,
        UUID.fromString("018f0000-0000-7000-8000-000000000004"),
        "Incline Bench Press",
        "STRENGTH",
        Boolean.FALSE,
        UUID.fromString("018f0000-0000-7000-8000-000000000005"),
        "exercise note",
        (short) 4,
        (short) 8,
        null,
        new BigDecimal("60.0"),
        90,
        (short) 120,
        UUID.fromString("018f0000-0000-7000-8000-000000000006"),
        (short) 2,
        "WORKING",
        (short) 8,
        "8-10",
        new BigDecimal("62.5"),
        Boolean.TRUE,
        45,
        new BigDecimal("1.5"),
        (short) 80,
        new BigDecimal("2.0"),
        new BigDecimal("8.5"),
        (short) 90,
        Boolean.TRUE,
        "set note");
  }

  /** {@code row} with its exercise's frozen per-set rep plan replaced. */
  public static SessionExportRow withTargetSetReps(SessionExportRow row, String... targetSetReps) {
    return new SessionExportRow(
        row.sessionId(),
        row.routineId(),
        row.performedOn(),
        row.place(),
        row.status(),
        row.startedAt(),
        row.completedAt(),
        row.sessionDurationSeconds(),
        row.perceivedEffort(),
        row.sessionNote(),
        row.sessionExerciseId(),
        row.orderIndex(),
        row.exerciseId(),
        row.exerciseName(),
        row.kind(),
        row.bodyweight(),
        row.supersetGroup(),
        row.exerciseNote(),
        row.targetSets(),
        row.targetReps(),
        targetSetReps,
        row.targetWeightKg(),
        row.targetDurationSeconds(),
        row.targetRestSeconds(),
        row.setId(),
        row.setIndex(),
        row.setType(),
        row.reps(),
        row.repsLabel(),
        row.weightKg(),
        row.perSide(),
        row.setDurationSeconds(),
        row.distanceKm(),
        row.rpm(),
        row.rir(),
        row.rpe(),
        row.restSeconds(),
        row.completed(),
        row.setNote());
  }

  /** Only what a session cannot be without; every optional component null. */
  public static SessionExportRow sparseRow() {
    return sessionOnly(
        UUID.fromString("018f0000-0000-7000-8000-00000000000a"), LocalDate.parse("2026-06-02"));
  }

  /**
   * A session with no exercises or sets, on the given date.
   *
   * <p>The status is a real one. {@code SessionStatus} has two values, {@code DRAFT} and {@code
   * COMPLETED}; this fixture said {@code PLANNED} until the parser began checking enum spellings,
   * and every test that round-tripped it was asserting against a status the application cannot
   * hold.
   */
  public static SessionExportRow sessionOnly(UUID sessionId, LocalDate performedOn) {
    return new SessionExportRow(
        sessionId,
        null,
        performedOn,
        null,
        "DRAFT",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  /**
   * One logged set, addressed by the ids and the name an import actually decides on. Everything
   * else is what a real row carries, so the write path is exercised rather than stubbed.
   *
   * <p>A {@code null} {@code exerciseId} is the interesting case: the row names an exercise and
   * leaves the import to resolve it.
   */
  public static SessionExportRow loggedSet(
      UUID sessionId,
      UUID sessionExerciseId,
      UUID setId,
      UUID exerciseId,
      String exerciseName,
      short orderIndex,
      short setIndex,
      short reps,
      String weightKg) {
    return new SessionExportRow(
        sessionId,
        null, // routineId
        LocalDate.parse("2026-06-01"),
        null, // place
        "COMPLETED",
        Instant.parse("2026-06-01T08:00:00Z"),
        Instant.parse("2026-06-01T09:00:00Z"),
        3600,
        (short) 7,
        "session note",
        sessionExerciseId,
        orderIndex,
        exerciseId,
        exerciseName,
        "STRENGTH",
        Boolean.FALSE,
        null, // supersetGroup
        null, // exerciseNote
        null, // targetSets
        null, // targetReps
        null, // targetSetReps
        null, // targetWeightKg
        null, // targetDurationSeconds
        null, // targetRestSeconds
        setId,
        setIndex,
        "WORKING",
        reps,
        null, // repsLabel
        new BigDecimal(weightKg),
        null, // perSide
        null, // setDurationSeconds
        null, // distanceKm
        null, // rpm
        null, // rir
        null, // rpe
        null, // restSeconds
        Boolean.TRUE,
        null); // setNote
  }

  /** A row that carries nothing but the three ids an ownership check looks at. */
  public static SessionExportRow idsOnly(UUID sessionId, UUID sessionExerciseId, UUID setId) {
    return new SessionExportRow(
        sessionId,
        null,
        LocalDate.parse("2026-06-01"),
        null,
        "COMPLETED",
        null,
        null,
        null,
        null,
        null,
        sessionExerciseId,
        null,
        null,
        "Squat",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        setId,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
