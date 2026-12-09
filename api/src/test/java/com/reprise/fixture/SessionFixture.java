package com.reprise.fixture;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.common.util.UuidV7;

/**
 * A session row {@link TestDataFixture#session} has already committed, with a fluent way to add the
 * exercises beneath it and to fill in the session's own columns {@link TestDataFixture#session}
 * leaves at their defaults.
 */
public final class SessionFixture {

  private final JdbcTemplate jdbc;
  private final UUID id;

  SessionFixture(JdbcTemplate jdbc, UUID id) {
    this.jdbc = jdbc;
    this.id = id;
  }

  public UUID id() {
    return id;
  }

  /**
   * Adds one custom-named exercise at {@code orderIndex} and applies {@code customize} to add its
   * sets. Never references the catalogue — {@link #withExercise(UUID, int, Function)} is the
   * overload for that.
   */
  public SessionFixture withExercise(
      String name, int orderIndex, Function<ExerciseFixture, ExerciseFixture> customize) {
    UUID exerciseId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, custom_name, order_index, kind) "
            + "VALUES (?, ?, ?, ?, 'STRENGTH')",
        exerciseId,
        id,
        name,
        orderIndex);
    customize.apply(new ExerciseFixture(jdbc, exerciseId));
    return this;
  }

  /**
   * Adds one exercise at {@code orderIndex} that references a catalogue row by {@code exerciseId}
   * rather than carrying its own name — so {@code COALESCE(e.name, se.custom_name)} resolves
   * through the join instead of falling back to a custom name, the arm {@link #withExercise(String,
   * int, Function)} can never exercise.
   */
  public SessionFixture withExercise(
      UUID exerciseId, int orderIndex, Function<ExerciseFixture, ExerciseFixture> customize) {
    UUID sessionExerciseId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind) "
            + "VALUES (?, ?, ?, ?, 'STRENGTH')",
        sessionExerciseId,
        id,
        exerciseId,
        orderIndex);
    customize.apply(new ExerciseFixture(jdbc, sessionExerciseId));
    return this;
  }

  public SessionFixture withRoutine(UUID routineId) {
    return update("routine_id", routineId);
  }

  public SessionFixture withPlace(UUID placeId) {
    return update("place_id", placeId);
  }

  public SessionFixture withStatus(String status) {
    return update("status", status);
  }

  public SessionFixture withStartedAt(Instant startedAt) {
    return update("started_at", Timestamp.from(startedAt));
  }

  public SessionFixture withCompletedAt(Instant completedAt) {
    return update("completed_at", Timestamp.from(completedAt));
  }

  public SessionFixture withDurationSeconds(int seconds) {
    return update("duration_seconds", seconds);
  }

  public SessionFixture withPerceivedEffort(int effort) {
    return update("perceived_effort", (short) effort);
  }

  public SessionFixture withNote(String note) {
    return update("note", note);
  }

  private SessionFixture update(String column, Object value) {
    jdbc.update("UPDATE workout_sessions SET " + column + " = ? WHERE id = ?", value, id);
    return this;
  }
}
