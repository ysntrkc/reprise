package com.reprise.importer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.reprise.session.SessionExerciseKind;
import com.reprise.session.SetType;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * Rebuilds one session's write request from the flat rows that described it.
 *
 * <p>The rows arrive one per set, so the two levels above each set repeat; exercises are regrouped
 * by {@code session_exercise_id} where the file carries one and by order and name where it does
 * not, which is the only key a foreign file has.
 *
 * <p>A row has only a place name. The caller supplies a place id only when it resolved a unique
 * match for this owner; this builder never invents a place.
 *
 * <p>An absent or unrecognised status is written COMPLETED (spec §2.2); the unrecognised value
 * still raises its preview problem.
 */
final class ImportWriteBuilder {

  private ImportWriteBuilder() {}

  /** One write request per session in the file, shared by preview and confirm. */
  static List<CreateSessionRequest> sessions(List<ResolvedRow> rows, Map<String, UUID> placeIds) {
    Map<ImportGrouping.SessionKey, List<ResolvedRow>> sessions = new LinkedHashMap<>();
    for (ResolvedRow row : rows) {
      sessions
          .computeIfAbsent(ImportGrouping.sessionKey(row.row()), key -> new ArrayList<>())
          .add(row);
    }
    return sessions.values().stream()
        .map(
            group -> {
              SessionExportRow first = group.get(0).row();
              UUID placeId = newSessionWithPlace(first) ? placeIds.get(first.place()) : null;
              return create(first.sessionId(), placeId, group);
            })
        .toList();
  }

  static boolean newSessionWithPlace(SessionExportRow row) {
    return row.sessionId() == null && row.place() != null && !row.place().isBlank();
  }

  static CreateSessionRequest create(UUID sessionId, UUID placeId, List<ResolvedRow> rows) {
    SessionExportRow first = rows.get(0).row();
    return new CreateSessionRequest(
        sessionId,
        first.performedOn(),
        placeId,
        ImportResolution.status(first.status()),
        first.startedAt(),
        ImportResolution.completedAt(first),
        first.sessionDurationSeconds(),
        first.perceivedEffort(),
        first.sessionNote(),
        first.routineId(),
        null,
        exercises(rows));
  }

  private static List<SessionExerciseFields> exercises(List<ResolvedRow> rows) {
    Map<String, List<ResolvedRow>> grouped = new LinkedHashMap<>();
    for (ResolvedRow row : rows) {
      if (carriesNoExercise(row)) {
        continue;
      }
      grouped
          .computeIfAbsent(ImportGrouping.exerciseKey(row.row()), key -> new ArrayList<>())
          .add(row);
    }
    List<SessionExerciseFields> exercises = new ArrayList<>();
    for (List<ResolvedRow> group : grouped.values()) {
      exercises.add(exercise(group));
    }
    return exercises;
  }

  private static SessionExerciseFields exercise(List<ResolvedRow> group) {
    SessionExportRow first = group.get(0).row();
    UUID exerciseId = group.get(0).exerciseId();
    SessionExerciseKind kind = ImportResolution.kind(group.stream().map(ResolvedRow::row).toList());
    return new SessionExerciseFields(
        first.sessionExerciseId(),
        exerciseId,
        exerciseId == null ? first.exerciseName() : null,
        first.orderIndex(),
        kind,
        first.supersetGroup(),
        first.bodyweight(),
        first.targetSets(),
        first.targetReps(),
        targetSetReps(kind, first),
        first.targetWeightKg(),
        first.targetDurationSeconds(),
        first.targetRestSeconds(),
        first.exerciseNote(),
        sets(group));
  }

  /** The frozen plan belongs to strength entries only; the session write refuses it elsewhere. */
  private static List<String> targetSetReps(SessionExerciseKind kind, SessionExportRow first) {
    return kind == SessionExerciseKind.STRENGTH && first.targetSetReps() != null
        ? List.of(first.targetSetReps())
        : null;
  }

  private static List<ExerciseSetFields> sets(List<ResolvedRow> group) {
    List<ExerciseSetFields> sets = new ArrayList<>();
    for (ResolvedRow resolved : group) {
      SessionExportRow row = resolved.row();
      if (carriesNoSet(row)) {
        continue;
      }
      sets.add(
          new ExerciseSetFields(
              row.setId(),
              row.setIndex(),
              ImportResolution.value(SetType.class, row.setType()),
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
              row.setNote()));
    }
    return sets;
  }

  /**
   * A session with no exercises is exported as one row whose exercise and set columns are all
   * empty. Without this, that row would be rebuilt as an exercise with neither an id nor a name and
   * the whole import would be refused -- which is what the round trip caught.
   */
  static boolean carriesNoExercise(ResolvedRow resolved) {
    return carriesNoExercise(resolved.row(), resolved.exerciseId());
  }

  static boolean carriesNoExercise(SessionExportRow row) {
    return carriesNoExercise(row, row.exerciseId());
  }

  private static boolean carriesNoExercise(SessionExportRow row, UUID exerciseId) {
    String name = row.exerciseName();
    return exerciseId == null && (name == null || name.isBlank());
  }

  /** A session or an exercise with nothing logged under it is a real row; an empty set is not. */
  static boolean carriesNoSet(SessionExportRow row) {
    return row.setId() == null
        && row.setIndex() == null
        && row.reps() == null
        && row.weightKg() == null
        && row.setDurationSeconds() == null
        && row.distanceKm() == null
        && row.rpm() == null;
  }
}
