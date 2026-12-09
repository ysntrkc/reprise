package com.reprise.export;

import java.math.BigDecimal;
import java.util.function.Function;

import com.reprise.session.dto.response.SessionExportRow;

/**
 * One exported column: its header and how to read it off a row.
 *
 * <p>Declaration order mirrors {@link SessionExportRow}'s component order block for block --
 * session, then session exercise, then set -- because {@link ExportProfile#FULL} is every column in
 * declaration order, and that order must match {@code ExportRowRepository}'s SELECT list, which
 * binds into the row positionally.
 *
 * <p>Three duration columns exist and they are three different quantities -- the session's own, the
 * exercise's target, and the set's. None may be called {@code duration_seconds} alone, because a
 * CSV header cannot carry a name twice and the collision would be silent.
 */
public enum ExportColumn implements ColumnDefinition<SessionExportRow> {
  // session
  SESSION_ID("session_id", r -> text(r.sessionId())),
  ROUTINE_ID("routine_id", r -> text(r.routineId())),
  PERFORMED_ON("performed_on", r -> text(r.performedOn()), "2026-09-22"),
  PLACE("place", SessionExportRow::place, "Home Gym"),
  STATUS("status", SessionExportRow::status),
  STARTED_AT("started_at", r -> text(r.startedAt())),
  COMPLETED_AT("completed_at", r -> text(r.completedAt())),
  SESSION_DURATION_SECONDS("session_duration_seconds", r -> text(r.sessionDurationSeconds())),
  PERCEIVED_EFFORT("perceived_effort", r -> text(r.perceivedEffort())),
  SESSION_NOTE("session_note", SessionExportRow::sessionNote, "Felt strong"),
  // session exercise
  SESSION_EXERCISE_ID("session_exercise_id", r -> text(r.sessionExerciseId())),
  ORDER_INDEX("order_index", r -> text(r.orderIndex())),
  EXERCISE_ID("exercise_id", r -> text(r.exerciseId())),
  EXERCISE_NAME("exercise_name", SessionExportRow::exerciseName, "Bench Press"),
  KIND("kind", SessionExportRow::kind),
  IS_BODYWEIGHT("is_bodyweight", r -> text(r.bodyweight())),
  SUPERSET_GROUP("superset_group", r -> text(r.supersetGroup())),
  EXERCISE_NOTE("exercise_note", SessionExportRow::exerciseNote),
  TARGET_SETS("target_sets", r -> text(r.targetSets())),
  TARGET_REPS("target_reps", r -> text(r.targetReps())),
  TARGET_WEIGHT_KG("target_weight_kg", r -> text(r.targetWeightKg())),
  TARGET_DURATION_SECONDS("target_duration_seconds", r -> text(r.targetDurationSeconds())),
  TARGET_REST_SECONDS("target_rest_seconds", r -> text(r.targetRestSeconds())),
  // set
  SET_ID("set_id", r -> text(r.setId())),
  SET_INDEX("set_index", r -> text(r.setIndex()), "1"),
  SET_TYPE("set_type", SessionExportRow::setType, "WORKING"),
  REPS("reps", r -> text(r.reps()), "8"),
  REPS_LABEL("reps_label", SessionExportRow::repsLabel),
  WEIGHT_KG("weight_kg", r -> text(r.weightKg()), "62.50"),
  PER_SIDE("per_side", r -> text(r.perSide()), "false"),
  SET_DURATION_SECONDS("set_duration_seconds", r -> text(r.setDurationSeconds()), "45"),
  DISTANCE_KM("distance_km", r -> text(r.distanceKm()), "5.00"),
  RPM("rpm", r -> text(r.rpm())),
  RIR("rir", r -> text(r.rir()), "2.0"),
  RPE("rpe", r -> text(r.rpe()), null),
  REST_SECONDS("rest_seconds", r -> text(r.restSeconds())),
  IS_COMPLETED("is_completed", r -> text(r.completed()), "true"),
  SET_NOTE("set_note", SessionExportRow::setNote);

  private final String header;
  private final Function<SessionExportRow, String> extractor;
  private final String example;

  ExportColumn(String header, Function<SessionExportRow, String> extractor) {
    this(header, extractor, "");
  }

  ExportColumn(String header, Function<SessionExportRow, String> extractor, String example) {
    this.header = header;
    this.extractor = extractor;
    this.example = example;
  }

  @Override
  public String header() {
    return header;
  }

  /** Never null: an absent value is the empty string, so a CSV cell is empty rather than "null". */
  @Override
  public String read(SessionExportRow row) {
    String value = extractor.apply(row);
    return value == null ? "" : value;
  }

  /**
   * Example text used only by the generated session-import template. Null means the template must
   * leave this alternative field absent: RIR and RPE may not both be present on one set.
   */
  public String example() {
    return example;
  }

  private static String text(Object value) {
    return value == null ? null : value.toString();
  }

  /**
   * {@code toPlainString} deliberately: {@code toString} can emit scientific notation, and the
   * scale carries meaning -- 62.50 was entered, 62.5 is a different string and would break the
   * byte-identical round trip.
   */
  private static String text(BigDecimal value) {
    return value == null ? null : value.toPlainString();
  }
}
