package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;

/**
 * The delete path against real PostgreSQL, one level deeper than {@code RoutineDeleteIT}: the
 * tombstone the session gets, the one it hands to every live exercise <b>and every live set beneath
 * them</b>, and the single instant all three levels carry.
 *
 * <p>Every assertion reads {@code deleted_at} <b>by column name through {@link JdbcTemplate}</b>,
 * never through a returned entity, after {@link EntityManager#clear()} — the same reasoning {@code
 * RoutineDeleteIT}'s own javadoc gives: a dropped child that {@code findById} still returns proves
 * nothing about whether the row is tombstoned or merely cached.
 *
 * <p>The service's {@code Clock} here is the real one {@code JpaConfig} wires — {@code
 * Clock.systemUTC()} — because this class is a {@code @SpringBootTest} and asks for no fixed clock
 * of its own. That is deliberate: against a fixed test clock, two reads of it return the identical
 * instant regardless of whether the production code reads it once or twice, so the "one instant,
 * not two" assertion below would pass even if {@code delete} read the clock separately for the
 * session and for {@link SessionExerciseReconciler#tombstoneAll} — only a real, moving clock can
 * catch that.
 */
class SessionDeleteIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  // Copied from SessionReplaceIT/SessionPatchIT — AbstractIntegrationTest supplies neither jdbc
  // nor this helper. Promoting both was attempted and reverted: 39 of the 61 existing IT files
  // already declare a private insertUser(...) of their own, and javac refuses to compile a
  // private method whose signature matches an inherited *final* one — "cannot override ...
  // overridden method is final" — even though a private method cannot truly override anything.
  // Promoting without `final` was not attempted; the brief's own escape hatch ("if that turns out
  // to require editing them, don't") applies as soon as the `final` version alone breaks every
  // file that already declares its own.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Delete Probe");
    return id;
  }

  /**
   * The whole cascade in one call: a session with two exercises, each carrying one set. Deleting
   * tombstones the session, both exercises and both sets, all five rows sharing one {@code
   * deleted_at}.
   */
  @Test
  void should_tombstoneTheSessionAndEveryLiveChildAtOneInstant_when_deleting() {
    // given: a session with two exercises, each carrying one live set
    UUID owner = insertUser(uniqueEmail("session-delete-cascade"));
    UUID sessionId = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    UUID firstSet = UuidV7.generate();
    UUID secondSet = UuidV7.generate();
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
                exercise(first, "Squat", (short) 0, List.of(set(firstSet, (short) 0))),
                exercise(second, "Row", (short) 1, List.of(set(secondSet, (short) 0))))),
        null);

    // when
    workoutSessionService.delete(owner, sessionId, version(sessionId));
    entityManager.clear();

    // then: the session carries a tombstone, and so does every exercise and every set beneath them
    Instant sessionDeletedAt = deletedAt("workout_sessions", sessionId);
    assertThat(sessionDeletedAt).isNotNull();
    Instant firstExerciseDeletedAt = deletedAt("session_exercises", first);
    Instant secondExerciseDeletedAt = deletedAt("session_exercises", second);
    Instant firstSetDeletedAt = deletedAt("exercise_sets", firstSet);
    Instant secondSetDeletedAt = deletedAt("exercise_sets", secondSet);

    // and: one instant, not several — two reads of a real clock differ by microseconds, and a sync
    // feed replaying this deletion would then show children leaving before their parent
    assertThat(
            List.of(
                firstExerciseDeletedAt,
                secondExerciseDeletedAt,
                firstSetDeletedAt,
                secondSetDeletedAt))
        .containsOnly(sessionDeletedAt);

    // and: the rows are still there — a hard delete would be re-inserted by the next sync from a
    // device that still holds them, which is what BR-08's tombstone exists to prevent
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE session_id = ?",
                Integer.class,
                sessionId))
        .isEqualTo(2);
  }

  /**
   * A child already tombstoned by an earlier replacement keeps its <b>original</b> timestamp; a
   * delete that re-stamped it would restart BR-08's 90-day retention clock on a row that has been
   * gone for a while already. Exercised at both levels in one scenario: the replacement drops one
   * whole exercise (its own one set tombstoned with it by {@code reconcile}'s own cascade), and the
   * delete that follows must leave that exercise and that set exactly as they were while still
   * tombstoning the exercise (and set) that stayed live.
   */
  @Test
  void should_keepTheOriginalTombstone_when_aChildWasAlreadyDeleted() {
    // given: two exercises, one of which a replacement will drop before the session is deleted
    UUID owner = insertUser(uniqueEmail("session-delete-retention"));
    UUID sessionId = UuidV7.generate();
    UUID kept = UuidV7.generate();
    UUID keptSet = UuidV7.generate();
    UUID dropped = UuidV7.generate();
    UUID droppedSet = UuidV7.generate();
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
                exercise(kept, "Squat", (short) 0, List.of(set(keptSet, (short) 0))),
                exercise(dropped, "Lunges", (short) 1, List.of(set(droppedSet, (short) 0))))),
        null);
    workoutSessionService.replace(
        owner,
        sessionId,
        version(sessionId),
        new ReplaceSessionRequest(
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(exercise(kept, "Squat", (short) 0, List.of(set(keptSet, (short) 0)))),
            null),
        null);
    entityManager.clear();
    Instant droppedExerciseAt = deletedAt("session_exercises", dropped);
    Instant droppedSetAt = deletedAt("exercise_sets", droppedSet);
    assertThat(droppedExerciseAt).isNotNull();
    assertThat(droppedSetAt).isNotNull();

    // when
    workoutSessionService.delete(owner, sessionId, version(sessionId));
    entityManager.clear();

    // then: the old tombstones are untouched
    assertThat(deletedAt("session_exercises", dropped)).isEqualTo(droppedExerciseAt);
    assertThat(deletedAt("exercise_sets", droppedSet)).isEqualTo(droppedSetAt);

    // and: the exercise (and set) that were still live got the parent's own instant
    Instant sessionDeletedAt = deletedAt("workout_sessions", sessionId);
    assertThat(deletedAt("session_exercises", kept)).isEqualTo(sessionDeletedAt);
    assertThat(deletedAt("exercise_sets", keptSet)).isEqualTo(sessionDeletedAt);
  }

  @Test
  void should_answerNotFoundOnEveryLaterRead_when_theSessionIsDeleted() {
    // given: the tombstone is what makes a deleted session a 404 everywhere
    UUID owner = insertUser(uniqueEmail("session-delete-gone"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);

    // when
    workoutSessionService.delete(owner, sessionId, version(sessionId));

    // then
    assertThatThrownBy(() -> workoutSessionService.get(owner, sessionId))
        .isInstanceOf(ResourceNotFoundException.class);

    // and: deleting it again is a 404 too, not a second tombstone
    assertThatThrownBy(() -> workoutSessionService.delete(owner, sessionId, version(sessionId)))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_answerAConflictCarryingTheServerVersion_when_theIfMatchIsStale() {
    // given: a session already written once, so its version has moved past what the client holds,
    // and a child exercise present so a refused delete's effect on it can be checked too
    UUID owner = insertUser(uniqueEmail("session-delete-stale"));
    UUID sessionId = UuidV7.generate();
    UUID exerciseId = UuidV7.generate();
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
            List.of(exercise(exerciseId, "Squat", (short) 0, List.of()))),
        null);
    workoutSessionService.replace(
        owner,
        sessionId,
        version(sessionId),
        new ReplaceSessionRequest(
            LocalDate.parse("2026-08-16"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(exercise(exerciseId, "Squat", (short) 0, List.of())),
            null),
        null);
    int current = version(sessionId);

    // when / then: the version on the wire is read from the row, not a constant, so a service
    // reporting the wrong number would still be caught
    assertThat(
            catchThrowableOfType(
                VersionConflictException.class,
                () -> workoutSessionService.delete(owner, sessionId, current - 1)))
        .extracting(VersionConflictException::serverVersion)
        .isEqualTo(current);

    // and: nothing was tombstoned on the way to the refusal — the session's own row, and the
    // child row a refused delete never reached either
    entityManager.clear();
    assertThat(deletedAt("workout_sessions", sessionId)).isNull();
    assertThat(deletedAt("session_exercises", exerciseId)).isNull();
  }

  /**
   * The {@code deleted_at} column of one row, read as a {@link Timestamp} and converted here rather
   * than asked for as an {@code Instant}: the PostgreSQL driver's {@code getObject(int, Class)} has
   * no {@code Instant} branch, so the conversion has to happen on this side either way — the same
   * helper {@code RoutineDeleteIT} carries.
   */
  private Instant deletedAt(String table, UUID id) {
    Timestamp stamp =
        jdbc.queryForObject(
            "SELECT deleted_at FROM " + table + " WHERE id = ?", Timestamp.class, id);
    return stamp == null ? null : stamp.toInstant();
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
