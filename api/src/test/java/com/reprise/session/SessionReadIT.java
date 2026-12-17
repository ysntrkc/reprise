package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * The read path against real PostgreSQL: {@code get}'s owner scoping, tombstone filter and child
 * pairing, none of which a mocked repository can prove.
 *
 * <p>Not {@code @Transactional}: {@code WorkoutSessionService.create} and {@code .get} are each
 * transactional on their own, matching {@code SessionCreateIT}. Every session used here is written
 * through {@code create} rather than by hand through {@code jdbc}, so the exercise and set ids
 * already carry the server's own dense order by the time {@code get} reads them back.
 */
class SessionReadIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private Clock clock;

  // Copied from SessionCreateIT — AbstractIntegrationTest supplies neither jdbc nor this helper.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Read Probe");
    return id;
  }

  @Test
  void should_returnExercisesInOrderIndexOrderAndEachOnesSetsInSetIndexOrder_when_found() {
    // given: two exercises, each carrying two sets, both exercise order and both exercises' set
    // order sent out of sequence — create() renumbers everything densely before it is stored
    UUID owner = insertUser("session-read-happy@example.com");
    UUID sessionId = UuidV7.generate();
    UUID benchId = UuidV7.generate();
    UUID squatId = UuidV7.generate();
    UUID benchSetOneId = UuidV7.generate();
    UUID benchSetTwoId = UuidV7.generate();
    UUID squatSetOneId = UuidV7.generate();
    UUID squatSetTwoId = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            sessionId,
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(
                exercise(
                    benchId,
                    "Bench Press",
                    (short) 9,
                    List.of(set(benchSetTwoId, (short) 9), set(benchSetOneId, (short) 1))),
                exercise(
                    squatId,
                    "Back Squat",
                    (short) 2,
                    List.of(set(squatSetTwoId, (short) 9), set(squatSetOneId, (short) 1))))),
        null);

    // when
    WorkoutSessionResponse response = workoutSessionService.get(owner, sessionId);

    // then: squat sorts first (order_index 2 < 9), bench second
    assertThat(response.exercises())
        .extracting(SessionExerciseResponse::id, SessionExerciseResponse::orderIndex)
        .containsExactly(tuple(squatId, (short) 0), tuple(benchId, (short) 1));

    // and: the first exercise's (squat's) sets are dense-ordered — closing the gap SessionCreateIT
    // already closes for the first exercise
    assertThat(response.exercises().get(0).sets())
        .extracting(ExerciseSetResponse::id, ExerciseSetResponse::setIndex)
        .containsExactly(tuple(squatSetOneId, (short) 0), tuple(squatSetTwoId, (short) 1));

    // and: the second exercise's (bench's) sets are dense-ordered too — SessionCreateIT never
    // asserts this for anything but the first exercise, so this closes that gap for the second
    assertThat(response.exercises().get(1).sets())
        .extracting(ExerciseSetResponse::id, ExerciseSetResponse::setIndex)
        .containsExactly(tuple(benchSetOneId, (short) 0), tuple(benchSetTwoId, (short) 1));
  }

  @Test
  void should_returnEmptyExercises_when_theSessionHasNone() {
    // given: a session created with no exercises at all
    UUID owner = insertUser("session-read-empty@example.com");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);

    // when
    WorkoutSessionResponse response = workoutSessionService.get(owner, sessionId);

    // then: an empty list, never null
    assertThat(response.exercises()).isNotNull().isEmpty();
  }

  @Test
  void should_throwResourceNotFound_when_theSessionDoesNotExist() {
    // given: no session was ever created with this id
    UUID owner = insertUser("session-read-missing@example.com");

    // when / then
    assertThatThrownBy(() -> workoutSessionService.get(owner, UuidV7.generate()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_throwResourceNotFound_when_theSessionIsTombstoned() {
    // given: a session that exists but has been soft-deleted
    UUID owner = insertUser("session-read-tombstoned@example.com");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(clock.instant()),
        sessionId);

    // when / then: 404, not a soft-deleted row handed back
    assertThatThrownBy(() -> workoutSessionService.get(owner, sessionId))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_throwResourceNotFound_when_theSessionBelongsToAnotherUser() {
    // given: session created by one user, read attempted by a different one
    UUID owner = insertUser("session-read-owner@example.com");
    UUID stranger = insertUser("session-read-stranger@example.com");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);

    // when / then: 404, not 403 — the stranger has no business knowing this session exists
    assertThatThrownBy(() -> workoutSessionService.get(stranger, sessionId))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  private static CreateSessionRequest minimal(UUID sessionId) {
    return new CreateSessionRequest(
        sessionId,
        LocalDate.parse("2026-08-15"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of());
  }

  private static SessionExerciseFields exercise(
      UUID id, String customName, Short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        null,
        customName,
        orderIndex,
        SessionExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        sets);
  }

  private static ExerciseSetFields set(UUID id, Short setIndex) {
    return new ExerciseSetFields(
        id,
        setIndex,
        SetType.WORKING,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
