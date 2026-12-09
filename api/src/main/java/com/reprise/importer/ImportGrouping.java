package com.reprise.importer;

import com.reprise.session.dto.response.SessionExportRow;

/** Keys for the row groups used by import confirm and preview notices. */
final class ImportGrouping {

  private ImportGrouping() {}

  /**
   * A file of ours groups by session id. A foreign one has only when the workout started if its app
   * said, which keeps two workouts on one day apart, and otherwise just the day it was performed.
   */
  static String sessionKey(SessionExportRow row) {
    if (row.sessionId() != null) {
      return row.sessionId().toString();
    }
    return String.valueOf(row.startedAt() != null ? row.startedAt() : row.performedOn());
  }

  static String exerciseKey(SessionExportRow row) {
    return row.sessionExerciseId() != null
        ? row.sessionExerciseId().toString()
        : row.orderIndex() + "|" + row.exerciseName();
  }
}
