package com.reprise.importer;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.session.SessionStatus;
import com.reprise.session.dto.response.SessionExportRow;

final class ImportNotices {

  private static final DateTimeFormatter COMPLETION_FORMAT =
      DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

  /** A session BR-03 would refuse to replace; see {@code SessionImportWriter#replaceRefusals}. */
  static final String REPLACE_REFUSED =
      "Completed more than 48 hours ago; this file would change its completion, so confirm will"
          + " be refused. Remove this session from the file or keep its original completed_at.";

  private ImportNotices() {}

  /**
   * What reading a Strong export assumed. It always speaks, because the file never says: the unit
   * is the caller's, and a wrong one would otherwise pass for a strong lifter. Distances follow the
   * weights, so both are named.
   */
  static List<ImportNotice> strong(WeightUnit unit, int restTimersSkipped) {
    boolean pounds = unit == WeightUnit.LB;
    List<ImportNotice> notices = new ArrayList<>();
    notices.add(
        new ImportNotice(
            null,
            "Strong does not record the unit; weights were read as "
                + unit.name().toLowerCase(Locale.ROOT)
                + ". Change Settings → Weights in and upload again if that is wrong."));
    notices.add(
        new ImportNotice(
            null,
            "Strong distances follow the weight unit; they were read as "
                + (pounds ? "miles" : "km")
                + "."));
    if (restTimersSkipped > 0) {
      notices.add(
          new ImportNotice(
              null,
              restTimersSkipped == 1
                  ? "1 Rest Timer row was skipped."
                  : restTimersSkipped + " Rest Timer rows were skipped."));
    }
    return List.copyOf(notices);
  }

  static List<ImportNotice> of(List<SessionExportRow> rows) {
    Map<ImportGrouping.SessionKey, List<SessionExportRow>> sessions = new LinkedHashMap<>();
    for (SessionExportRow row : rows) {
      sessions.computeIfAbsent(ImportGrouping.sessionKey(row), key -> new ArrayList<>()).add(row);
    }
    List<ImportNotice> notices = new ArrayList<>();
    for (List<SessionExportRow> session : sessions.values()) {
      if (session.get(0).performedOn() == null) {
        continue;
      }
      addSessionNotice(session.get(0), notices);
      addExerciseNotices(session, notices);
    }
    return List.copyOf(notices);
  }

  private static void addSessionNotice(SessionExportRow first, List<ImportNotice> notices) {
    List<String> messages = new ArrayList<>();
    if (ImportResolution.value(SessionStatus.class, first.status()) == null) {
      messages.add("Will be imported as completed.");
    }
    if (ImportResolution.completedAtEstimated(first)) {
      messages.add(
          "No completion time in the file; recorded as "
              + COMPLETION_FORMAT.format(ImportResolution.completedAt(first))
              + ". Sessions older than 48 hours cannot be reopened.");
    }
    if (!messages.isEmpty()) {
      notices.add(new ImportNotice(first.performedOn(), String.join(" ", messages)));
    }
  }

  private static void addExerciseNotices(
      List<SessionExportRow> session, List<ImportNotice> notices) {
    Map<String, List<SessionExportRow>> exercises = new LinkedHashMap<>();
    for (SessionExportRow row : session) {
      if (!ImportWriteBuilder.carriesNoExercise(row)) {
        exercises
            .computeIfAbsent(ImportGrouping.exerciseKey(row), key -> new ArrayList<>())
            .add(row);
      }
    }
    for (List<SessionExportRow> exercise : exercises.values()) {
      ImportResolution.inferredKind(exercise)
          .ifPresent(
              kind ->
                  notices.add(
                      new ImportNotice(
                          exercise.get(0).performedOn(),
                          "\""
                              + exercise.get(0).exerciseName()
                              + "\" will be logged as "
                              + kind.name().toLowerCase(Locale.ROOT)
                              + " (inferred from its measures).")));
    }
  }
}
