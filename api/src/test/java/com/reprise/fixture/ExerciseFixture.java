package com.reprise.fixture;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.common.util.UuidV7;

/**
 * A session-exercise row {@link SessionFixture#withExercise} has already committed, with a fluent
 * way to add its sets.
 */
public final class ExerciseFixture {

  private final JdbcTemplate jdbc;
  private final UUID sessionExerciseId;

  ExerciseFixture(JdbcTemplate jdbc, UUID sessionExerciseId) {
    this.jdbc = jdbc;
    this.sessionExerciseId = sessionExerciseId;
  }

  /** A live, completed working set. */
  public ExerciseFixture withSet(int setIndex, int reps, String weightKg) {
    return insertSet(setIndex, reps, weightKg, false);
  }

  /**
   * A set tombstoned at insert time — the soft-delete edge case a reader must not surface. {@code
   * deleted_at} is stamped by PostgreSQL's own {@code now()} rather than an injected {@link
   * java.time.Clock}: this fixture has none to inject, and the exact instant is not what any test
   * asserts on — only that the column is non-null.
   */
  public ExerciseFixture withDeletedSet(int setIndex, int reps, String weightKg) {
    return insertSet(setIndex, reps, weightKg, true);
  }

  /**
   * A live set, handed back as a {@link SetFixture} so its remaining columns — {@code set_type},
   * {@code reps_label}, {@code per_side}, {@code duration_seconds}, {@code distance_km}, {@code
   * rpm}, {@code rir}/{@code rpe}, {@code rest_seconds}, {@code is_completed}, {@code note} — can
   * be filled in one at a time. {@link #withSet} leaves all of those at their column defaults,
   * which is the minimal shape most tests want; this is the escape hatch for the one that wants
   * every column given a distinct value.
   */
  public SetFixture fullSet(int setIndex, int reps, String weightKg) {
    UUID setId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercise_sets (id, session_exercise_id, set_index, reps, weight_kg) "
            + "VALUES (?, ?, ?, ?, ?)",
        setId,
        sessionExerciseId,
        setIndex,
        reps,
        new BigDecimal(weightKg));
    return new SetFixture(jdbc, setId);
  }

  public ExerciseFixture withBodyweight(boolean bodyweight) {
    return update("is_bodyweight", bodyweight);
  }

  public ExerciseFixture withSupersetGroup(UUID group) {
    return update("superset_group", group);
  }

  public ExerciseFixture withExerciseNote(String note) {
    return update("note", note);
  }

  /** The five {@code target*} columns, all in one call — they are one prescription, not five. */
  public ExerciseFixture withTargets(
      int targetSets,
      int targetReps,
      String targetWeightKg,
      int targetDurationSeconds,
      int targetRestSeconds) {
    jdbc.update(
        "UPDATE session_exercises SET target_sets = ?, target_reps = ?, target_weight_kg = ?, "
            + "target_duration_seconds = ?, target_rest_seconds = ? WHERE id = ?",
        (short) targetSets,
        (short) targetReps,
        new BigDecimal(targetWeightKg),
        targetDurationSeconds,
        (short) targetRestSeconds,
        sessionExerciseId);
    return this;
  }

  private ExerciseFixture insertSet(int setIndex, int reps, String weightKg, boolean deleted) {
    jdbc.update(
        "INSERT INTO exercise_sets "
            + "(id, session_exercise_id, set_index, reps, weight_kg, deleted_at) "
            + "VALUES (?, ?, ?, ?, ?, "
            + (deleted ? "now())" : "NULL)"),
        UuidV7.generate(),
        sessionExerciseId,
        setIndex,
        reps,
        new BigDecimal(weightKg));
    return this;
  }

  private ExerciseFixture update(String column, Object value) {
    jdbc.update(
        "UPDATE session_exercises SET " + column + " = ? WHERE id = ?", value, sessionExerciseId);
    return this;
  }
}
