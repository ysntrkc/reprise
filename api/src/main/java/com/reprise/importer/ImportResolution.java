package com.reprise.importer;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.reprise.session.SessionExerciseKind;
import com.reprise.session.SessionStatus;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * Pure import decisions from spec §2 and §3.6. The confirm writer uses them, and preview notices
 * can use the same decisions.
 */
final class ImportResolution {

  static final LocalTime ESTIMATED_COMPLETION = LocalTime.NOON;

  private ImportResolution() {}

  static SessionStatus status(String fileStatus) {
    return value(SessionStatus.class, fileStatus) == SessionStatus.DRAFT
        ? SessionStatus.DRAFT
        : SessionStatus.COMPLETED;
  }

  static Instant completedAt(SessionExportRow first) {
    if (status(first.status()) == SessionStatus.DRAFT || first.completedAt() != null) {
      return first.completedAt();
    }
    if (first.startedAt() != null && first.sessionDurationSeconds() != null) {
      return first.startedAt().plusSeconds(first.sessionDurationSeconds());
    }
    if (first.startedAt() != null) {
      return first.startedAt();
    }
    if (first.performedOn() != null) {
      return first.performedOn().atTime(ESTIMATED_COMPLETION).toInstant(ZoneOffset.UTC);
    }
    return null;
  }

  static boolean completedAtEstimated(SessionExportRow first) {
    return status(first.status()) == SessionStatus.COMPLETED
        && first.completedAt() == null
        && (first.startedAt() == null || first.sessionDurationSeconds() == null)
        && (first.startedAt() != null || first.performedOn() != null);
  }

  static Optional<SessionExerciseKind> inferredKind(List<SessionExportRow> exerciseRows) {
    if (exerciseRows.isEmpty() || fileKind(exerciseRows) != null) {
      return Optional.empty();
    }
    if (exerciseRows.stream().anyMatch(row -> row.reps() != null || row.weightKg() != null)) {
      return Optional.of(SessionExerciseKind.STRENGTH);
    }
    if (exerciseRows.stream().anyMatch(row -> row.distanceKm() != null || row.rpm() != null)) {
      return Optional.of(SessionExerciseKind.CARDIO);
    }
    if (exerciseRows.stream().anyMatch(row -> row.setDurationSeconds() != null)) {
      return Optional.of(SessionExerciseKind.HOLD);
    }
    return Optional.empty();
  }

  static SessionExerciseKind kind(List<SessionExportRow> exerciseRows) {
    SessionExerciseKind stated = fileKind(exerciseRows);
    return stated != null ? stated : inferredKind(exerciseRows).orElse(null);
  }

  private static SessionExerciseKind fileKind(List<SessionExportRow> exerciseRows) {
    for (SessionExportRow row : exerciseRows) {
      SessionExerciseKind kind = value(SessionExerciseKind.class, row.kind());
      if (kind != null) {
        return kind;
      }
    }
    return null;
  }

  static <E extends Enum<E>> E value(Class<E> type, String name) {
    if (name == null || name.isBlank()) {
      return null;
    }
    try {
      return Enum.valueOf(type, name.strip().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return null;
    }
  }
}
