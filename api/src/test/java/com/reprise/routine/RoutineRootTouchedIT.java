package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;

/**
 * The routine analogue of {@code com.reprise.session.SessionRootTouchedIT}: a change to only a
 * child's {@code targetReps} must still move {@code routines.updated_at}, or the feed never emits a
 * routine whose exercises changed. Asserted against real rows rather than assumed from {@code
 * RoutineService.replace}'s use of {@code PESSIMISTIC_FORCE_INCREMENT}, exactly as {@code
 * SessionRootTouchedIT} does for the session aggregate.
 *
 * <p><b>Deliberately not {@code @Transactional}</b>, for the identical reason {@code
 * SessionRootTouchedIT} gives: {@code replace}'s forced increment is a no-op on an entity inserted
 * earlier in the same still-open transaction, since there is no concurrent reader to protect
 * against yet. Two real, separately-committed transactions — matching how {@code create} and a
 * later {@code replace} actually arrive — are required to observe it. Explicit truncation before
 * and after each test cleans up the separately committed rows.
 */
class RoutineRootTouchedIT extends AbstractIntegrationTest {

  @Autowired private RoutineService routineService;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @Test
  void should_moveTheRootsUpdatedAt_when_onlyAChildsTargetRepsChanges() {
    // given: a routine whose single entry targets 10 reps
    UUID userId = insertUser(uniqueEmail("routine-root-touched"));
    UUID exerciseId = insertExercise("Overhead Press");
    RoutineDetailResponse created =
        routineService.create(userId, routineWithTargetReps(exerciseId, "10"), null);
    Instant before = updatedAtOf(created.id());

    // when: a replace changes nothing but that entry's targetReps
    RoutineDetailResponse replaced =
        routineService.replace(
            userId,
            created.id(),
            created.version(),
            replaceWithTargetReps(created, exerciseId, "12"),
            null);

    // then: the root row was written, so the feed will emit it
    assertThat(updatedAtOf(created.id())).isAfter(before);
    // and: the response carries the same instant the row now holds, not the pre-touch one — a
    // client that stores the response's updatedAt as its per-record high-water mark must not be
    // handed a stale value that makes the feed re-deliver this record forever
    assertThat(replaced.updatedAt()).isEqualTo(updatedAtOf(created.id()));
  }

  private Instant updatedAtOf(UUID routineId) {
    return jdbc.queryForObject(
            "SELECT updated_at FROM routines WHERE id = ?", java.sql.Timestamp.class, routineId)
        .toInstant();
  }

  // Fixtures: build the request bodies. Follows RoutineFromSessionIT's helpers, which insert
  // users and exercises with the same two statements.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine Root Touched Probe");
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

  private CreateRoutineRequest routineWithTargetReps(UUID exerciseId, String targetReps) {
    RoutineExerciseFields entry =
        new RoutineExerciseFields(
            UuidV7.generate(),
            exerciseId,
            null,
            (short) 0,
            RoutineExerciseKind.STRENGTH,
            null,
            null,
            (short) 3,
            targetReps,
            null,
            null,
            null,
            null,
            null,
            null);
    return new CreateRoutineRequest(
        UuidV7.generate(), "Root Touched Routine", null, null, null, List.of(entry));
  }

  private ReplaceRoutineRequest replaceWithTargetReps(
      RoutineDetailResponse created, UUID exerciseId, String targetReps) {
    RoutineExerciseFields entry =
        new RoutineExerciseFields(
            created.exercises().get(0).id(),
            exerciseId,
            null,
            (short) 0,
            RoutineExerciseKind.STRENGTH,
            null,
            null,
            (short) 3,
            targetReps,
            null,
            null,
            null,
            null,
            null,
            null);
    return new ReplaceRoutineRequest(
        created.name(),
        created.description(),
        created.placeId(),
        created.archived(),
        null,
        List.of(entry),
        null);
  }
}
