package com.reprise.export.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.reprise.export.SymptomExportRow;
import com.reprise.session.dto.response.SessionExportRow;

/** Formats training context for a symptom entry linked to a workout session. */
final class TrainingContextFormatter {

  private TrainingContextFormatter() {}

  static String format(
      SymptomExportRow symptom,
      LocalDate reportFrom,
      LocalDate reportTo,
      Set<UUID> deletedSessionIds,
      List<SessionExportRow> workingSets) {
    String sessionState = checkSessionState(symptom, reportFrom, reportTo, deletedSessionIds);
    if (sessionState != null) {
      return sessionState;
    }
    List<SessionExportRow> matching =
        workingSets.stream()
            .filter(set -> symptom.relatedSessionId().equals(set.sessionId()))
            .filter(set -> matchesExercise(symptom, set))
            .toList();
    if (matching.isEmpty()) {
      return "";
    }
    String exerciseName = resolveExerciseName(symptom, matching.getFirst());
    String setsFormatted = formatSets(matching);
    return setsFormatted.isEmpty() ? "" : exerciseName + " — " + setsFormatted;
  }

  private static String checkSessionState(
      SymptomExportRow symptom, LocalDate from, LocalDate to, Set<UUID> deletedSessionIds) {
    UUID sessionId = symptom.relatedSessionId();
    if (sessionId == null) {
      return "";
    }
    if (deletedSessionIds.contains(sessionId)) {
      return "Session deleted";
    }
    LocalDate performedOn = symptom.sessionPerformedOn();
    if (performedOn == null) {
      return "";
    }
    if (isOutsideRange(performedOn, from, to)) {
      return "Session on " + performedOn + " (not in this report's range)";
    }
    return null;
  }

  private static String formatSets(List<SessionExportRow> sets) {
    return sets.stream()
        .map(TrainingContextFormatter::formatSet)
        .filter(s -> !s.isEmpty())
        .collect(Collectors.joining(", "));
  }

  static boolean isOutsideRange(LocalDate date, LocalDate from, LocalDate to) {
    return (from != null && date.isBefore(from)) || (to != null && date.isAfter(to));
  }

  static boolean matchesExercise(SymptomExportRow symptom, SessionExportRow set) {
    if (symptom.relatedExerciseId() != null) {
      return symptom.relatedExerciseId().equals(set.exerciseId());
    }
    if (symptom.customExerciseName() != null && set.exerciseId() == null) {
      String symptomCustom = symptom.customExerciseName().trim();
      String setExerciseName = set.exerciseName() == null ? "" : set.exerciseName().trim();
      return symptomCustom.equalsIgnoreCase(setExerciseName);
    }
    return false;
  }

  private static String resolveExerciseName(SymptomExportRow symptom, SessionExportRow set) {
    if (set.exerciseName() != null && !set.exerciseName().isBlank()) {
      return set.exerciseName().trim();
    }
    if (symptom.exerciseName() != null && !symptom.exerciseName().isBlank()) {
      return symptom.exerciseName().trim();
    }
    return symptom.customExerciseName() == null ? "" : symptom.customExerciseName().trim();
  }

  /**
   * One set as it reads in the report: {@code 40 kg/side × 8} for strength, {@code 5 km in 30:00}
   * for cardio, {@code 45 s} for a hold. A label stands in for a count it replaces.
   */
  static String formatSet(SessionExportRow set) {
    String load = loadAndReps(set);
    String cardio = distanceAndDuration(set);
    if (load.isEmpty() || cardio.isEmpty()) {
      return load + cardio;
    }
    return load + " \u00b7 " + cardio;
  }

  private static String loadAndReps(SessionExportRow set) {
    String weight = "";
    if (set.weightKg() != null) {
      weight = plain(set.weightKg()) + " kg" + (Boolean.TRUE.equals(set.perSide()) ? "/side" : "");
    }
    String reps = set.reps() != null ? set.reps().toString() : blankToEmpty(set.repsLabel());
    if (weight.isEmpty() || reps.isEmpty()) {
      return weight + reps;
    }
    return weight + " \u00d7 " + reps;
  }

  private static String distanceAndDuration(SessionExportRow set) {
    String distance = set.distanceKm() == null ? "" : plain(set.distanceKm()) + " km";
    String duration = set.setDurationSeconds() == null ? "" : duration(set.setDurationSeconds());
    if (distance.isEmpty() || duration.isEmpty()) {
      return distance + duration;
    }
    return distance + " in " + duration;
  }

  private static String duration(int seconds) {
    if (seconds < 60) {
      return seconds + " s";
    }
    return (seconds / 60) + ":" + String.format(Locale.ROOT, "%02d", seconds % 60);
  }

  private static String plain(BigDecimal value) {
    return value.stripTrailingZeros().toPlainString();
  }

  private static String blankToEmpty(String value) {
    return value == null || value.isBlank() ? "" : value.trim();
  }
}
