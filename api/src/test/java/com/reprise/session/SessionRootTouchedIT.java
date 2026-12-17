package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * The premise of aggregate-level pull: a change to any child must move its root's {@code
 * updated_at}, or the feed never emits a session whose sets changed and the client keeps a stale
 * copy with nothing to indicate it. Asserted here against real rows rather than assumed from {@code
 * WorkoutSessionService.replace}'s use of {@code PESSIMISTIC_FORCE_INCREMENT}.
 *
 * <p><b>Deliberately not {@code @Transactional}</b>, unlike most of this package's IT classes.
 * {@code replace}'s forced increment is exactly what proves the premise, but Hibernate skips
 * re-forcing a version bump on an entity that was inserted earlier in the very same still-open
 * transaction — there is no concurrent reader to protect against yet, so a wrapping
 * {@code @Transactional} that shares one persistence context across {@code create} and {@code
 * replace} makes the forced increment a no-op and the assertion below fails for a reason that has
 * nothing to do with the premise it exists to check. Two real, separately-committed transactions —
 * matching how {@code create} and a later {@code replace} actually arrive, as two separate requests
 * — are required to observe it. Not being {@code @Transactional} also means this class's rows
 * outlive the test and stay in the shared Testcontainers instance for the rest of the run, so
 * {@link AbstractIntegrationTest#uniqueEmail} is used here to avoid colliding with another class's
 * rows — the same way {@code SessionReplaceIT} does.
 */
class SessionRootTouchedIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_moveTheRootsUpdatedAt_when_onlyASetChanges() {
    // given: a session whose single set records 10 reps
    UUID userId = insertUser(uniqueEmail("root-touched"));
    UUID exerciseId = insertExercise("Bench Press");
    WorkoutSessionResponse created =
        workoutSessionService.create(userId, sessionWithReps(exerciseId, (short) 10), null);
    Instant before = updatedAtOf(created.id());

    // when: a replace changes nothing but that set's reps
    WorkoutSessionResponse replaced =
        workoutSessionService.replace(
            userId,
            created.id(),
            created.version(),
            replaceWithReps(created, exerciseId, (short) 12),
            null);

    // then: the root row was written, so the feed will emit it
    assertThat(updatedAtOf(created.id())).isAfter(before);
    // and: the response carries the same instant the row now holds, not the pre-touch one — a
    // client that stores the response's updatedAt as its per-record high-water mark must not be
    // handed a stale value that makes the feed re-deliver this record forever
    assertThat(replaced.updatedAt()).isEqualTo(updatedAtOf(created.id()));
  }

  private Instant updatedAtOf(UUID sessionId) {
    return jdbc.queryForObject(
            "SELECT updated_at FROM workout_sessions WHERE id = ?",
            java.sql.Timestamp.class,
            sessionId)
        .toInstant();
  }

  // Fixtures: build the request bodies. Follows SessionFromRoutineIT's helpers, which insert
  // users and exercises with the same two statements.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Root Touched Probe");
    return id;
  }

  private UUID insertExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'USER')",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  private CreateSessionRequest sessionWithReps(UUID exerciseId, short reps) {
    ExerciseSetFields set =
        new ExerciseSetFields(
            UuidV7.generate(),
            (short) 0,
            SetType.WORKING,
            reps,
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
    SessionExerciseFields entry =
        new SessionExerciseFields(
            UuidV7.generate(),
            exerciseId,
            null,
            (short) 0,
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
            List.of(set));
    return new CreateSessionRequest(
        UuidV7.generate(),
        LocalDate.of(2026, 3, 14),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(entry));
  }

  private ReplaceSessionRequest replaceWithReps(
      WorkoutSessionResponse created, UUID exerciseId, short reps) {
    ExerciseSetFields set =
        new ExerciseSetFields(
            created.exercises().get(0).sets().get(0).id(),
            (short) 0,
            SetType.WORKING,
            reps,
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
    SessionExerciseFields entry =
        new SessionExerciseFields(
            created.exercises().get(0).id(),
            exerciseId,
            null,
            (short) 0,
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
            List.of(set));
    return new ReplaceSessionRequest(
        created.performedOn(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(entry),
        null);
  }
}
