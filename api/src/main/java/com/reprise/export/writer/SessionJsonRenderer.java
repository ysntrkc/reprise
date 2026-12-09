package com.reprise.export.writer;

import java.io.OutputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.export.ExportColumn;
import com.reprise.export.ExportProfile;
import com.reprise.export.dto.response.ExportEnvelope;
import com.reprise.session.dto.response.SessionExportRow;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;

/**
 * Re-nests the flat rows into {@code sessions[].exercises[].sets[]}. Grouping reads {@link
 * SessionExportRow#sessionId()} and {@link SessionExportRow#sessionExerciseId()} directly off the
 * row -- those keys exist regardless of which columns a profile carries -- while the fields
 * actually written at each level come only from {@link ExportProfile#columns()}, split three ways
 * by {@link #SESSION_COLUMNS}, {@link #SESSION_EXERCISE_COLUMNS} and {@link #SET_COLUMNS}. This is
 * how a {@code SUMMARY} JSON export is kept unable to drift from a {@code SUMMARY} CSV export: both
 * read the same {@link ExportColumn#read(SessionExportRow)}.
 *
 * <p>That shared projection is also why every value here is a JSON string and an absent value is an
 * empty one rather than a null: {@code ExportColumn.read} returns the text CSV needs, and typing
 * the JSON would mean a second projection beside it -- the drift the single source exists to
 * prevent. The envelope's own {@code from} and {@code to} are the exception, because they never go
 * through a column.
 */
@Component
public class SessionJsonRenderer {

  /**
   * Mirrors {@link SessionExportRow}'s "session" component block. Kept in sync by hand: adding a
   * column to that block means adding it here too, the same obligation {@code ExportColumn}'s own
   * javadoc already places on its declaration order.
   */
  private static final Set<ExportColumn> SESSION_COLUMNS =
      EnumSet.of(
          ExportColumn.SESSION_ID,
          ExportColumn.ROUTINE_ID,
          ExportColumn.PERFORMED_ON,
          ExportColumn.PLACE,
          ExportColumn.STATUS,
          ExportColumn.STARTED_AT,
          ExportColumn.COMPLETED_AT,
          ExportColumn.SESSION_DURATION_SECONDS,
          ExportColumn.PERCEIVED_EFFORT,
          ExportColumn.SESSION_NOTE);

  /** Mirrors the "session exercise" block. */
  private static final Set<ExportColumn> SESSION_EXERCISE_COLUMNS =
      EnumSet.of(
          ExportColumn.SESSION_EXERCISE_ID,
          ExportColumn.ORDER_INDEX,
          ExportColumn.EXERCISE_ID,
          ExportColumn.EXERCISE_NAME,
          ExportColumn.KIND,
          ExportColumn.IS_BODYWEIGHT,
          ExportColumn.SUPERSET_GROUP,
          ExportColumn.EXERCISE_NOTE,
          ExportColumn.TARGET_SETS,
          ExportColumn.TARGET_REPS,
          ExportColumn.TARGET_WEIGHT_KG,
          ExportColumn.TARGET_DURATION_SECONDS,
          ExportColumn.TARGET_REST_SECONDS);

  /** Mirrors the "set" block. */
  private static final Set<ExportColumn> SET_COLUMNS =
      EnumSet.of(
          ExportColumn.SET_ID,
          ExportColumn.SET_INDEX,
          ExportColumn.SET_TYPE,
          ExportColumn.REPS,
          ExportColumn.REPS_LABEL,
          ExportColumn.WEIGHT_KG,
          ExportColumn.PER_SIDE,
          ExportColumn.SET_DURATION_SECONDS,
          ExportColumn.DISTANCE_KM,
          ExportColumn.RPM,
          ExportColumn.RIR,
          ExportColumn.RPE,
          ExportColumn.REST_SECONDS,
          ExportColumn.IS_COMPLETED,
          ExportColumn.SET_NOTE);

  private static final String EXERCISES_KEY = "exercises";
  private static final String SETS_KEY = "sets";

  private final Clock clock;
  private final ObjectWriter objectWriter;

  public SessionJsonRenderer(Clock clock, ObjectMapper objectMapper) {
    this.clock = clock;
    this.objectWriter = ExportJson.alwaysIncludeWriter(objectMapper);
  }

  public void write(List<SessionExportRow> rows, ExportProfile profile, OutputStream out) {
    List<ExportColumn> columns = profile.columns();
    List<ExportColumn> sessionColumns = columns.stream().filter(SESSION_COLUMNS::contains).toList();
    List<ExportColumn> exerciseColumns =
        columns.stream().filter(SESSION_EXERCISE_COLUMNS::contains).toList();
    List<ExportColumn> setColumns = columns.stream().filter(SET_COLUMNS::contains).toList();

    ExportEnvelope envelope =
        new ExportEnvelope(
            ExportEnvelope.CURRENT_SCHEMA_VERSION,
            profile.name(),
            clock.instant(),
            earliestPerformedOn(rows),
            latestPerformedOn(rows),
            nestSessions(rows, sessionColumns, exerciseColumns, setColumns));

    objectWriter.writeValue(out, envelope);
  }

  public void writeTemplate(OutputStream out) {
    List<ExportColumn> columns = ExportProfile.SUMMARY.columns();
    Map<String, Object> session = example(columns, SESSION_COLUMNS);
    Map<String, Object> exercise = example(columns, SESSION_EXERCISE_COLUMNS);
    Map<String, Object> set = example(columns, SET_COLUMNS);
    exercise.put(SETS_KEY, List.of(set));
    session.put(EXERCISES_KEY, List.of(exercise));

    LocalDate date = LocalDate.parse(ExportColumn.PERFORMED_ON.example());
    ExportEnvelope envelope =
        new ExportEnvelope(
            ExportEnvelope.CURRENT_SCHEMA_VERSION,
            ExportProfile.SUMMARY.name(),
            clock.instant(),
            date,
            date,
            List.of(session));
    objectWriter.writeValue(out, envelope);
  }

  private static List<Map<String, Object>> nestSessions(
      List<SessionExportRow> rows,
      List<ExportColumn> sessionColumns,
      List<ExportColumn> exerciseColumns,
      List<ExportColumn> setColumns) {
    List<Map<String, Object>> sessions = new ArrayList<>();
    UUID currentSessionId = null;
    List<Map<String, Object>> currentExercises = null;
    UUID currentSessionExerciseId = null;
    List<Map<String, Object>> currentSets = null;

    for (SessionExportRow row : rows) {
      if (!Objects.equals(row.sessionId(), currentSessionId)) {
        currentExercises = new ArrayList<>();
        Map<String, Object> session = project(row, sessionColumns);
        session.put(EXERCISES_KEY, currentExercises);
        sessions.add(session);
        currentSessionId = row.sessionId();
        currentSessionExerciseId = null;
        currentSets = null;
      }

      if (row.sessionExerciseId() != null
          && !row.sessionExerciseId().equals(currentSessionExerciseId)) {
        currentSets = new ArrayList<>();
        currentExercises.add(projectExercise(row, exerciseColumns, currentSets));
        currentSessionExerciseId = row.sessionExerciseId();
      }

      if (row.setId() != null) {
        currentSets.add(project(row, setColumns));
      }
    }
    return sessions;
  }

  private static Map<String, Object> projectExercise(
      SessionExportRow row, List<ExportColumn> columns, List<Map<String, Object>> sets) {
    Map<String, Object> exercise = project(row, columns);
    exercise.put("targetSetReps", row.targetSetReps());
    exercise.put(SETS_KEY, sets);
    return exercise;
  }

  private static Map<String, Object> project(SessionExportRow row, List<ExportColumn> columns) {
    Map<String, Object> map = new LinkedHashMap<>();
    for (ExportColumn column : columns) {
      map.put(column.header(), column.read(row));
    }
    return map;
  }

  private static Map<String, Object> example(List<ExportColumn> columns, Set<ExportColumn> level) {
    Map<String, Object> values = new LinkedHashMap<>();
    for (ExportColumn column : columns) {
      if (level.contains(column)) {
        values.put(column.header(), column.example());
      }
    }
    return values;
  }

  private static LocalDate earliestPerformedOn(List<SessionExportRow> rows) {
    return rows.stream()
        .map(SessionExportRow::performedOn)
        .filter(Objects::nonNull)
        .min(Comparator.naturalOrder())
        .orElse(null);
  }

  private static LocalDate latestPerformedOn(List<SessionExportRow> rows) {
    return rows.stream()
        .map(SessionExportRow::performedOn)
        .filter(Objects::nonNull)
        .max(Comparator.naturalOrder())
        .orElse(null);
  }
}
