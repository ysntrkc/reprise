package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The three effort constraints, proved by rejection. A CHECK that accepts everything is
 * indistinguishable from a working one until the day a bad row arrives, so none of these is tested
 * by inserting a valid row.
 *
 * <p>Written against jdbc rather than the entity deliberately: the point is what the database
 * refuses, and a future bean-validation annotation on the DTO must not be able to make this test
 * pass without the constraint existing.
 *
 * <p>{@code @Transactional} for the reason {@code SessionMappingIT}'s javadoc gives at length —
 * this class inserts real {@code users} rows into a container shared by every IT in the run, and an
 * absolute-count assertion elsewhere reds if they leak.
 */
@Transactional
class EffortScaleConstraintIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_refuseTheRow_when_bothEffortScalesAreSet() {
    // given: a set carrying RIR 2 and RPE 8 — the same judgement written twice
    UUID sessionExerciseId = fixture("both-scales@example.com", "Bench Press");

    // when / then: chk_sets_effort_scale refuses it
    assertThatThrownBy(
            () -> insertSet(sessionExerciseId, new BigDecimal("2.0"), new BigDecimal("8.0")))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("chk_sets_effort_scale");
  }

  @Test
  void should_refuseTheRow_when_rpeIsBelowItsFloor() {
    // given: RPE 5 — below the scale's floor of 6, which is where RIR's range and RPE's differ
    UUID sessionExerciseId = fixture("rpe-floor@example.com", "Back Squat");

    // when / then
    assertThatThrownBy(() -> insertSet(sessionExerciseId, null, new BigDecimal("5.0")))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("chk_sets_rpe");
  }

  /**
   * {@code chk_sets_rir}'s own 0–10 range, which predates the RPE scale and which the design
   * asserts is "still correct after the type widens" — V15 changed {@code rir} from {@code
   * smallint} to {@code numeric(3,1)}, and a CHECK that survived a type change untested is a CHECK
   * nobody has actually seen work since.
   */
  @Test
  void should_refuseTheRow_when_rirIsAboveItsCeiling() {
    // given: RIR 11 — above the scale's ceiling of 10
    UUID sessionExerciseId = fixture("rir-ceiling@example.com", "Barbell Curl");

    // when / then
    assertThatThrownBy(() -> insertSet(sessionExerciseId, new BigDecimal("11.0"), null))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("chk_sets_rir");
  }

  @Test
  void should_acceptTheRow_when_onlyOneScaleIsSet() {
    // given: RIR alone, and RPE alone, each on its own row
    UUID sessionExerciseId = fixture("one-scale@example.com", "Overhead Press");

    // when / then: neither throws — the constraints refuse the wrong rows, not every row. Stated
    // out loud rather than left to a bare call: an assertion nobody can see is one a future reader
    // deletes as dead code, and the acceptance half is what proves the three above are bounds
    // rather than blanket refusals.
    assertThatNoException()
        .isThrownBy(() -> insertSet(sessionExerciseId, new BigDecimal("2.5"), null));
    assertThatNoException()
        .isThrownBy(() -> insertSet(sessionExerciseId, null, new BigDecimal("7.5")));
  }

  private void insertSet(UUID sessionExerciseId, BigDecimal rir, BigDecimal rpe) {
    jdbc.update(
        "INSERT INTO exercise_sets (id, session_exercise_id, set_index, set_type, rir, rpe)"
            + " VALUES (?, ?, ?, 'WORKING', ?, ?)",
        UuidV7.generate(),
        sessionExerciseId,
        (short) 0,
        rir,
        rpe);
  }

  /** A user, an exercise, a session and a session exercise — the minimum an exercise_set needs. */
  private UUID fixture(String email, String exerciseName) {
    UUID userId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        userId,
        email,
        "$2a$12$notarealhash",
        "Effort Constraint Probe");
    UUID exerciseId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'USER')",
        exerciseId,
        exerciseName,
        exerciseName.toLowerCase());
    UUID sessionId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status)"
            + " VALUES (?, ?, DATE '2026-03-14', 'DRAFT')",
        sessionId,
        userId);
    UUID sessionExerciseId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind)"
            + " VALUES (?, ?, ?, ?, 'STRENGTH')",
        sessionExerciseId,
        sessionId,
        exerciseId,
        (short) 0);
    return sessionExerciseId;
  }
}
