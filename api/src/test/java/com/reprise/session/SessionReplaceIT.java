package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.VersionConflictException;
import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * The replacement path against real PostgreSQL — the session analogue of {@code RoutineReplaceIT},
 * one level deeper.
 *
 * <p>Two of this file's eight tests read {@code session_exercises} (and, in one of them, {@code
 * exercise_sets}) <b>by column through {@link JdbcTemplate}</b>, for the same reason {@code
 * RoutineReplaceIT}'s own javadoc gives: a dropped child that {@code findById} still returns proves
 * nothing about whether the row is tombstoned or merely cached — {@link EntityManager#clear()}
 * precedes those two tests' reads. Three more assert only {@code workout_sessions.version} and
 * never call {@code clear()}; of the two reopen-window tests, one asserts the thrown refusal plus
 * {@code version} and {@code status} read by {@code jdbc}, and one asserts the returned response.
 */
class SessionReplaceIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  // Copied from SessionCreateIT — AbstractIntegrationTest supplies neither jdbc nor this helper.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Replace Probe");
    return id;
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  /**
   * {@code source} follows the owner: {@code chk_exercises_source} admits only these two values.
   */
  private UUID insertExercise(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, primary_muscles,
                               secondary_muscles, image_paths, source, created_at, updated_at)
        VALUES (?, ?, ?, ?, '{}', '{}', '{}', ?, now(), now())
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT),
        ownerId == null ? "FREE_EXERCISE_DB" : "USER");
    return id;
  }

  /**
   * The four reconciliation outcomes {@code SessionExerciseReconciler} and {@code
   * ExerciseSetReconciler} document, at <b>both</b> levels of the aggregate, wired through the real
   * {@code replace} entry point rather than through the reconcilers directly — those are proved
   * correct in isolation by {@code SessionExerciseReconcilerIT} and {@code
   * ExerciseSetReconcilerTest}; what this test proves is that {@code replace} hands them the
   * payload that produces all four.
   *
   * <p>Two replacements. The first updates one exercise (and one of its sets), inserts a brand new
   * exercise (with a brand new set), and drops the other of the two pre-existing exercises entirely
   * — tombstoning it and, by cascade, its own one set. The second re-sends the dropped exercise's
   * id, alongside its dropped set's id, reviving both at once.
   */
  @Test
  void should_applyAllFourReconciliationOutcomes_atBothLevels_whenReplacingTwice() {
    // given: two exercises. One will be updated, one dropped (with its own set)
    UUID owner = insertUser(uniqueEmail("session-replace-outcomes"));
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
                exercise(kept, null, "Squat", (short) 0, List.of(set(keptSet, (short) 0, null))),
                exercise(
                    dropped,
                    null,
                    "Lunges",
                    (short) 1,
                    List.of(set(droppedSet, (short) 0, null))))),
        null);

    // when: replacement one — kept is updated (its set too), a new exercise (with a new set) is
    // inserted, and dropped is left out of the payload entirely
    UUID inserted = UuidV7.generate();
    UUID insertedSet = UuidV7.generate();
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
            List.of(
                exercise(
                    kept, null, "Front Squat", (short) 0, List.of(set(keptSet, (short) 0, "10"))),
                exercise(
                    inserted, null, "Row", (short) 1, List.of(set(insertedSet, (short) 0, null)))),
            null),
        null);
    entityManager.clear();

    // then: kept is updated in place, its set updated with it
    Map<String, Object> keptRow =
        jdbc.queryForMap("SELECT * FROM session_exercises WHERE id = ?", kept);
    assertThat(keptRow.get("custom_name")).isEqualTo("Front Squat");
    assertThat(keptRow.get("deleted_at")).isNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT reps_label FROM exercise_sets WHERE id = ?", String.class, keptSet))
        .isEqualTo("10");

    // and: the new exercise and its new set are inserted
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE id = ?", Integer.class, inserted))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM exercise_sets WHERE id = ?", Integer.class, insertedSet))
        .isEqualTo(1);

    // and: dropped is tombstoned, and its own set is tombstoned with it — never removed
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM session_exercises WHERE id = ?",
                Boolean.class,
                dropped))
        .isTrue();
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM exercise_sets WHERE id = ?",
                Boolean.class,
                droppedSet))
        .isTrue();

    // when: replacement two — dropped's id, and its set's id, both reappear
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
            List.of(
                exercise(
                    kept, null, "Front Squat", (short) 0, List.of(set(keptSet, (short) 0, "10"))),
                exercise(
                    inserted, null, "Row", (short) 1, List.of(set(insertedSet, (short) 0, null))),
                exercise(
                    dropped,
                    null,
                    "Lunges Reprised",
                    (short) 2,
                    List.of(set(droppedSet, (short) 0, null)))),
            null),
        null);
    entityManager.clear();

    // then: one row under each id — not two — and neither carries a tombstone any more
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE id = ?", Integer.class, dropped))
        .isEqualTo(1);
    Map<String, Object> revivedExercise =
        jdbc.queryForMap("SELECT * FROM session_exercises WHERE id = ?", dropped);
    assertThat(revivedExercise.get("deleted_at")).isNull();
    assertThat(revivedExercise.get("custom_name")).isEqualTo("Lunges Reprised");

    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM exercise_sets WHERE id = ?", Integer.class, droppedSet))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at FROM exercise_sets WHERE id = ?", Timestamp.class, droppedSet))
        .isNull();
  }

  @Test
  void should_refuseTheReplacement_when_anEntryNamesASecondUsersCustomExercise() {
    // given: the session is legitimately the caller's, so no ownership check on it catches this.
    // fk_session_exercises_exercise accepts any row in `exercises`, so without the visibility call
    // the stranger's exercise id lands in the caller's session.
    UUID owner = insertUser(uniqueEmail("session-replace-visible"));
    UUID stranger = insertUser(uniqueEmail("session-replace-stranger"));
    UUID theirs = insertExercise(stranger, "Their Secret Lift");
    UUID sessionId = UuidV7.generate();
    UUID original = UuidV7.generate();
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
            List.of(exercise(original, null, "Sled Push", (short) 0, List.of()))),
        null);

    // when
    Throwable thrown =
        catchThrowableOfType(
            InvalidRequestException.class,
            () ->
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
                        List.of(exercise(UuidV7.generate(), theirs, null, (short) 0, List.of())),
                        null),
                    null));
    entityManager.clear();

    // then: the stranger's id never reached the table
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE exercise_id = ?",
                Integer.class,
                theirs))
        .isZero();
    assertThat(thrown).hasMessageContaining("exercises[0].exerciseId");

    // and nothing else moved either — the original child is neither tombstoned nor replaced
    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM session_exercises WHERE session_id = ?", sessionId);
    assertThat(row.get("id")).isEqualTo(original);
    assertThat(row.get("deleted_at")).isNull();
  }

  @Test
  void should_answerAConflictCarryingTheServerVersion_when_theIfMatchIsStale() {
    // given: a session already written once, so its version has moved past what the client holds
    UUID owner = insertUser(uniqueEmail("session-replace-stale"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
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
            List.of(),
            null),
        null);
    int current = version(sessionId);

    // when / then: the version on the wire is the one the client must re-read — read here from the
    // row rather than a constant, so a service reporting the wrong number would still be caught
    assertThat(
            catchThrowableOfType(
                VersionConflictException.class,
                () ->
                    workoutSessionService.replace(
                        owner,
                        sessionId,
                        current - 1,
                        new ReplaceSessionRequest(
                            LocalDate.parse("2026-08-17"),
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            List.of(),
                            null),
                        null)))
        .extracting(VersionConflictException::serverVersion)
        .isEqualTo(current);
  }

  /**
   * The session's own {@code version} has to move even when the replacement changes nothing but the
   * exercise list — otherwise the aggregate's single {@code If-Match} does not guard the list it is
   * supposed to guard.
   *
   * <p><b>Measured: the delta is +1</b> when only the exercise list changed. {@code replace} takes
   * {@code PESSIMISTIC_FORCE_INCREMENT} unconditionally before the flush, exactly as {@code
   * RoutineService.replace} does, so the row moves even though Hibernate finds every session column
   * clean.
   */
  @Test
  void should_spendTheCallersVersion_when_onlyTheExerciseListChanged() {
    // given: a session the replacement will re-send field for field, unchanged
    UUID owner = insertUser(uniqueEmail("session-replace-version"));
    UUID placeId = insertPlace(owner, "Gym");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            sessionId,
            LocalDate.parse("2026-08-15"),
            placeId,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of()),
        null);
    int held = version(sessionId);

    // when: only the exercise list differs
    WorkoutSessionResponse response =
        workoutSessionService.replace(
            owner,
            sessionId,
            held,
            new ReplaceSessionRequest(
                LocalDate.parse("2026-08-15"),
                placeId,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(exercise(UuidV7.generate(), null, "Sled Push", (short) 0, List.of())),
                null),
            null);

    // then
    assertThat(version(sessionId)).isEqualTo(held + 1);
    assertThat(response.version()).isEqualTo(version(sessionId));

    // and the version the client came in with is spent — a replay of it is the promised 409
    assertThatThrownBy(
            () ->
                workoutSessionService.replace(
                    owner,
                    sessionId,
                    held,
                    new ReplaceSessionRequest(
                        LocalDate.parse("2026-08-15"),
                        placeId,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of(),
                        null),
                    null))
        .isInstanceOf(VersionConflictException.class);
  }

  /**
   * The other half of the increment. <b>Measured: the delta is +2</b> when a session field changed
   * as well — the forced increment and the dirty entity's own flush-time increment both apply,
   * exactly as {@code RoutineReplaceIT.should_moveTheVersionByTwo_when_aRoutineFieldChangedAsWell}
   * measures for the routine aggregate. Not a defect: the response is mapped after the flush and
   * always carries the row's own value, which the second assertion here holds down.
   */
  @Test
  void should_moveTheVersionByTwo_when_aSessionFieldChangedAsWell() {
    // given
    UUID owner = insertUser(uniqueEmail("session-replace-dirty"));
    UUID placeId = insertPlace(owner, "Outdoor");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    int held = version(sessionId);

    // when: the place changes, so Hibernate has a dirty field of its own to write
    WorkoutSessionResponse response =
        workoutSessionService.replace(
            owner,
            sessionId,
            held,
            new ReplaceSessionRequest(
                LocalDate.parse("2026-08-15"),
                placeId,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null),
            null);

    // then
    assertThat(version(sessionId)).isEqualTo(held + 2);
    assertThat(response.version()).isEqualTo(version(sessionId));
  }

  /**
   * BR-03 on the replace path (spec 2026-09-28 §3): a {@code PUT} that omits {@code status} asks
   * for {@code DRAFT}, so on a session completed 72 hours ago it is a reopen outside the window,
   * judged at the server clock because a REST call carries no {@code reopenedAt}. Backdated 72
   * hours — the technique {@code
   * SessionStateIT#should_refuseWith422_when_theReopenWindowHasElapsed} uses with 49 — so the
   * refusal is measured against a real row, not a stub.
   */
  @Test
  void should_refuseAndWriteNothing_when_aPutOmittingStatusWouldReopenPastTheWindow() {
    // given: completed, then backdated 72 hours — well past BR-03's 48-hour window
    UUID owner = insertUser(uniqueEmail("session-replace-put-refused"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    workoutSessionService.complete(
        owner, sessionId, version(sessionId), new CompleteSessionRequest(null));
    jdbc.update(
        "UPDATE workout_sessions SET completed_at = now() - interval '72 hours' WHERE id = ?",
        sessionId);
    entityManager.clear();
    int held = version(sessionId);

    // when: a replacement that carries neither status nor completedAt
    Throwable thrown =
        catchThrowable(
            () ->
                workoutSessionService.replace(
                    owner, sessionId, held, statusless(LocalDate.parse("2026-08-15")), null));

    // then: BR-03's refusal, and neither the version nor the status moved
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
    assertThat(version(sessionId)).isEqualTo(held);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("COMPLETED");
  }

  @Test
  void should_revertToDraft_when_aPutOmittingStatusArrivesInsideTheWindow() {
    // given: completed, then backdated 47 hours — inside the window
    UUID owner = insertUser(uniqueEmail("session-replace-put-inside"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    workoutSessionService.complete(
        owner, sessionId, version(sessionId), new CompleteSessionRequest(null));
    jdbc.update(
        "UPDATE workout_sessions SET completed_at = now() - interval '47 hours' WHERE id = ?",
        sessionId);
    entityManager.clear();

    // when
    WorkoutSessionResponse response =
        workoutSessionService.replace(
            owner, sessionId, version(sessionId), statusless(LocalDate.parse("2026-08-15")), null);

    // then: a full replace still means every field, including the defaulted status
    assertThat(response.status()).isEqualTo(SessionStatus.DRAFT);
    assertThat(response.completedAt()).isNull();
  }

  private static ReplaceSessionRequest statusless(LocalDate performedOn) {
    return new ReplaceSessionRequest(
        performedOn, null, null, null, null, null, null, null, null, List.of(), null);
  }

  /**
   * Regression for the resolver dropping {@code bodyweight} and {@code supersetGroup} on the
   * replace path — the sibling of {@code SessionCreateIT
   * #should_carryBodyweightAndSupersetGroup_when_created}, proving the identical resolver call
   * {@code SessionReplaceWriter#replace} makes rather than assuming it behaves like create's.
   */
  @Test
  void should_carryBodyweightAndSupersetGroup_when_replaced() {
    // given: an existing session with one plain exercise
    UUID owner = insertUser(uniqueEmail("session-replace-bodyweight-superset"));
    UUID sessionId = UuidV7.generate();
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
            List.of(exercise(UuidV7.generate(), null, "Row", (short) 0, List.of()))),
        null);

    // when: replaced with two adjacent entries sharing a superset key, the first bodyweight
    UUID firstId = UuidV7.generate();
    UUID secondId = UuidV7.generate();
    UUID group = UuidV7.generate();
    WorkoutSessionResponse response =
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
                List.of(
                    new SessionExerciseFields(
                        firstId,
                        null,
                        "Pull-Up",
                        (short) 0,
                        SessionExerciseKind.STRENGTH,
                        group,
                        true,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of()),
                    new SessionExerciseFields(
                        secondId,
                        null,
                        "Dip",
                        (short) 1,
                        SessionExerciseKind.STRENGTH,
                        group,
                        false,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of())),
                null),
            null);

    // then: the stored columns carry both values
    Map<String, Object> firstRow =
        jdbc.queryForMap(
            "SELECT is_bodyweight, superset_group FROM session_exercises WHERE id = ?", firstId);
    assertThat(firstRow.get("is_bodyweight")).isEqualTo(true);
    assertThat(firstRow.get("superset_group")).isEqualTo(group);
    Map<String, Object> secondRow =
        jdbc.queryForMap(
            "SELECT is_bodyweight, superset_group FROM session_exercises WHERE id = ?", secondId);
    assertThat(secondRow.get("is_bodyweight")).isEqualTo(false);
    assertThat(secondRow.get("superset_group")).isEqualTo(group);

    // and: the mapped response carries the same values back
    assertThat(response.exercises())
        .extracting(
            SessionExerciseResponse::id,
            SessionExerciseResponse::bodyweight,
            SessionExerciseResponse::supersetGroup)
        .containsExactlyInAnyOrder(tuple(firstId, true, group), tuple(secondId, false, group));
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
      UUID id, UUID exerciseId, String customName, Short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        exerciseId,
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

  private static ExerciseSetFields set(UUID id, Short setIndex, String repsLabel) {
    return new ExerciseSetFields(
        id,
        setIndex,
        SetType.WORKING,
        null,
        repsLabel,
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
