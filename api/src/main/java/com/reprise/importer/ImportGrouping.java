package com.reprise.importer;

import java.util.Map;
import java.util.Objects;

import com.reprise.export.ExportColumn;
import com.reprise.session.dto.response.SessionExportRow;

/** Keys for the row groups used by import confirm and preview notices. */
final class ImportGrouping {

  private ImportGrouping() {}

  record SessionKey(String identity, String place) {}

  /** IDs and start times take precedence; when all we have is a date, keep places apart. */
  static SessionKey sessionKey(SessionExportRow row) {
    if (row.sessionId() != null) {
      return new SessionKey(row.sessionId().toString(), null);
    }
    return sessionKey(
        Objects.toString(row.startedAt(), null),
        Objects.toString(row.performedOn(), null),
        row.place());
  }

  static SessionKey sessionKey(Map<String, String> cells) {
    return sessionKey(
        cells.get(ExportColumn.STARTED_AT.header()),
        cells.get(ExportColumn.PERFORMED_ON.header()),
        cells.get(ExportColumn.PLACE.header()));
  }

  private static SessionKey sessionKey(String start, String date, String place) {
    return start == null ? new SessionKey(date, place) : new SessionKey(start, null);
  }

  static String exerciseKey(SessionExportRow row) {
    return row.sessionExerciseId() != null
        ? row.sessionExerciseId().toString()
        : row.orderIndex() + "|" + row.exerciseName();
  }
}
