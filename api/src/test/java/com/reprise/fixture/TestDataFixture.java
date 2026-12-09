package com.reprise.fixture;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.common.util.UuidV7;

/**
 * Builds a user, a session and the exercises and sets beneath it, directly through JDBC — the same
 * pattern several session and sync integration tests already hand-roll for rows outside their own
 * test class, generalised so a test that needs a session tree in the database does not grow its own
 * copy.
 *
 * <p>Raw JDBC rather than {@code com.reprise.session}'s own repositories: this class lives in
 * {@code com.reprise.fixture}, and {@code WorkoutSessionRepository}, {@code
 * SessionExerciseRepository} and {@code ExerciseSetRepository} are package-private to {@code
 * com.reprise.session}. {@code UserRepository} is public, but {@code User.credentialsChangedAt} is
 * {@code NOT NULL} with a database default a JPA insert cannot fall back to — Hibernate names every
 * mapped column explicitly, so an entity that never sets the field writes an explicit {@code NULL}
 * rather than leaving the column for PostgreSQL's own {@code DEFAULT now()} — and its setter is
 * package-private to {@code com.reprise.user} besides. An INSERT that simply omits a column lets
 * the database default apply, which sidesteps both problems at once.
 */
public final class TestDataFixture {

  private final JdbcTemplate jdbc;

  public TestDataFixture(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** A new account, distinct from every other user this fixture creates. */
  public UserFixture user() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        "fixture-" + id + "@example.com",
        "$2a$12$notarealhash",
        "Fixture User");
    return new UserFixture(id);
  }

  /** A session on {@code performedOn}, owned by {@code userId}, with no exercises yet. */
  public SessionFixture session(UUID userId, LocalDate performedOn) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on) VALUES (?, ?, ?)",
        id,
        userId,
        performedOn);
    return new SessionFixture(jdbc, id);
  }

  /**
   * A routine owned by {@code ownerId}, for a test that needs {@code workout_sessions.routine_id}
   * to point at something real.
   */
  public UUID routine(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO routines (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  /**
   * A place owned by {@code ownerId}, for a test that needs {@code workout_sessions.place_id} to
   * point at something real.
   */
  public UUID place(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  /**
   * A catalogue exercise, for a test that needs {@code session_exercises.exercise_id} to resolve to
   * a real name through the join — as opposed to {@link SessionFixture#withExercise(String, int,
   * java.util.function.Function)}'s custom-named entries, which never reference this table.
   */
  public UUID exercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'USER')",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  /** A complete body-measurement row for export and owner-scoping integration tests. */
  public UUID measurement(
      UUID userId,
      LocalDate measuredOn,
      BigDecimal weightKg,
      BigDecimal bodyFatPercent,
      BigDecimal waistCm,
      BigDecimal chestCm,
      BigDecimal hipCm,
      BigDecimal armCm,
      BigDecimal thighCm,
      BigDecimal neckCm,
      String note) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO body_measurements (
            id, user_id, measured_on, weight_kg, body_fat_percent,
            waist_cm, chest_cm, hip_cm, arm_cm, thigh_cm, neck_cm, note)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        id,
        userId,
        measuredOn,
        weightKg,
        bodyFatPercent,
        waistCm,
        chestCm,
        hipCm,
        armCm,
        thighCm,
        neckCm,
        note);
    return id;
  }
}
