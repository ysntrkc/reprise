package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.VersionConflictException;
import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * {@code complete} and {@code reopen} against real PostgreSQL — the session analogue of {@code
 * SessionPatchIT}, one state transition instead of a field update. {@code chk_sessions_completed}
 * and {@code chk_sessions_effort} are exercised by writing through the service, not by hand: a test
 * that violated either at the JDBC layer would prove the constraint exists, not that this write
 * path satisfies it.
 *
 * <p>BR-03's far side is proved by backdating {@code completed_at} through {@link JdbcTemplate}
 * rather than by controlling the clock: {@code JpaConfig} wires a real {@code Clock.systemUTC()} in
 * every Spring context, {@code SessionStateIT} included, so the only way to place a stored session
 * outside the 48-hour window is to move the timestamp it is measured from, not the clock that
 * measures it. {@code SessionStateMachineTest} is where the boundary itself — 47h59m against 48h01m
 * — is pinned with a fixed {@link java.time.Clock}, precisely because an {@code IT} cannot control
 * one.
 */
class SessionStateIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  // Copied from SessionPatchIT — AbstractIntegrationTest supplies neither jdbc nor this helper.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session State Probe");
    return id;
  }

  @Test
  void should_completeADraftSession() {
    // given
    UUID owner = insertUser(uniqueEmail("session-state-complete"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    int held = version(sessionId);
    // a reference point from the database's own clock, not Instant.now() — AmbientClockGuardTest
    // forbids reading the system clock from test code exactly as it does from production code
    Instant before = jdbc.queryForObject("SELECT now()", Instant.class);

    // when
    WorkoutSessionResponse response =
        workoutSessionService.complete(
            owner, sessionId, held, new CompleteSessionRequest((short) 8));
    Instant after = jdbc.queryForObject("SELECT now()", Instant.class);

    // then: DRAFT to COMPLETED, completedAt from the server's own clock, effort stored, version up
    assertThat(response.status()).isEqualTo(SessionStatus.COMPLETED);
    assertThat(response.completedAt()).isBetween(before.minusSeconds(1), after.plusSeconds(1));
    assertThat(response.perceivedEffort()).isEqualTo((short) 8);
    assertThat(response.version()).isEqualTo(held + 1);
    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", sessionId);
    assertThat(row.get("status")).isEqualTo("COMPLETED");
  }

  @Test
  void should_refuseWith422_when_completingAnAlreadyCompletedSession() {
    // given
    UUID owner = insertUser(uniqueEmail("session-state-complete-twice"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    workoutSessionService.complete(
        owner, sessionId, version(sessionId), new CompleteSessionRequest(null));

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                workoutSessionService.complete(
                    owner, sessionId, version(sessionId), new CompleteSessionRequest(null)));

    // then
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void should_refuseWith409_when_theIfMatchIsStale_whileCompleting() {
    // given: BR-07 — a version the row has never reached is refused exactly like a stale one
    UUID owner = insertUser(uniqueEmail("session-state-complete-conflict"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                workoutSessionService.complete(
                    owner, sessionId, version(sessionId) + 1, new CompleteSessionRequest(null)));

    // then
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("DRAFT");
  }

  @Test
  void should_leaveTheExerciseListUntouched_when_completing() {
    // given: a session with one exercise and one set
    UUID owner = insertUser(uniqueEmail("session-state-complete-children"));
    UUID sessionId = UuidV7.generate();
    UUID exerciseId = UuidV7.generate();
    UUID setId = UuidV7.generate();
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
            List.of(exercise(exerciseId, "Row", (short) 0, List.of(set(setId, (short) 0))))),
        null);

    // when
    WorkoutSessionResponse response =
        workoutSessionService.complete(
            owner, sessionId, version(sessionId), new CompleteSessionRequest(null));

    // then: the response still carries the exercise and its set, untouched
    assertThat(response.exercises())
        .extracting(SessionExerciseResponse::id)
        .containsExactly(exerciseId);
    assertThat(response.exercises().getFirst().sets().getFirst().id()).isEqualTo(setId);
  }

  @Test
  void should_reopenACompletedSessionWithinTheWindow() {
    // given
    UUID owner = insertUser(uniqueEmail("session-state-reopen"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    workoutSessionService.complete(
        owner, sessionId, version(sessionId), new CompleteSessionRequest(null));
    int held = version(sessionId);

    // when
    WorkoutSessionResponse response = workoutSessionService.reopen(owner, sessionId, held);

    // then: DRAFT again, completedAt nulled — a DRAFT row carrying one would be a false record
    assertThat(response.status()).isEqualTo(SessionStatus.DRAFT);
    assertThat(response.completedAt()).isNull();
    assertThat(response.version()).isEqualTo(held + 1);
    entityManager.clear();
    assertThat(
            jdbc.queryForObject(
                "SELECT completed_at FROM workout_sessions WHERE id = ?", Instant.class, sessionId))
        .isNull();
  }

  @Test
  void should_refuseWith422_when_reopeningADraftSession() {
    // given: never completed, so there is nothing to reopen
    UUID owner = insertUser(uniqueEmail("session-state-reopen-draft"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);

    // when
    Throwable thrown =
        catchThrowable(() -> workoutSessionService.reopen(owner, sessionId, version(sessionId)));

    // then
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void should_refuseWith422_when_theReopenWindowHasElapsed() {
    // given: completed, then backdated well past BR-03's 48-hour window — see the class javadoc
    // for why this is done through JDBC rather than through the clock
    UUID owner = insertUser(uniqueEmail("session-state-reopen-late"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    workoutSessionService.complete(
        owner, sessionId, version(sessionId), new CompleteSessionRequest(null));
    jdbc.update(
        "UPDATE workout_sessions SET completed_at = now() - interval '49 hours' WHERE id = ?",
        sessionId);
    entityManager.clear();

    // when
    Throwable thrown =
        catchThrowable(() -> workoutSessionService.reopen(owner, sessionId, version(sessionId)));

    // then
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("COMPLETED");
  }

  private int version(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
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
