package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.security.CurrentUser;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.DraftSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.user.Role;

/**
 * {@link WorkoutSessionService#draftFromRoutine} end to end: the routine read through {@link
 * RoutineTemplate}, history read through {@link LastValuesReader}, composition through {@link
 * SessionDraftFactory}, and the insert through {@link SessionWritePipeline} — plus the by-name
 * proof that {@code routine_id} is written for the first time in this sub-project.
 *
 * <p>{@code @Transactional}, matching {@code SessionMappingIT} and {@code
 * LastValuesCrossProductIT}: this class inserts real rows through {@code insertUser} and the shared
 * Testcontainers instance serves every IT class in the run, so an uncommitted rollback keeps it
 * clean for whichever class runs after it.
 */
@Transactional
@AutoConfigureMockMvc
class SessionFromRoutineIT extends AbstractIntegrationTest {

  // 23:30 UTC, not 09:00: at 09:00 almost any zone within roughly (-9h, +14h) still resolves to
  // the same calendar date, so a production bug that read LocalDate.now(clock) — the system
  // default zone, not UTC — could pass the date assertion below by accident. A time near the UTC
  // day boundary makes the two zones disagree on the date itself.
  static final Instant FROZEN = Instant.parse("2026-08-20T23:30:00Z");

  /**
   * Replaces the production {@code clock} bean in place, the same mechanism {@code AuditingIT} uses
   * — a {@code @TestConfiguration} contributing a second {@code clock} bean cannot be used here
   * because Spring Boot leaves bean-definition overriding disabled.
   */
  @TestBean(name = "clock")
  private Clock clock;

  static Clock clock() {
    return Clock.fixed(FROZEN, ZoneOffset.UTC);
  }

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;
  @Autowired private MockMvc mockMvc;

  @BeforeEach
  @AfterEach
  void truncateUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  // Copied from SessionMappingIT / LastValuesCrossProductIT — AbstractIntegrationTest supplies
  // neither jdbc nor these helpers.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session From Routine Probe");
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

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  // workout_sessions.routine_id is a real FK to routines, so a minimal row is enough — no write
  // path in this package can create one, so it is inserted directly, as SessionRepositoryIT and
  // SessionHistoryIT already do for the identical reason.
  private UUID createRoutine(UUID owner) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name) VALUES (?, ?, ?)", id, owner, "Draft Source");
    return id;
  }

  private UUID createRoutineWithPlace(UUID owner, UUID placeId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, place_id) VALUES (?, ?, ?, ?)",
        id,
        owner,
        "Draft Source",
        placeId);
    return id;
  }

  private void addRoutineExercise(UUID routineId, UUID exerciseId, int orderIndex) {
    jdbc.update(
        "INSERT INTO routine_exercises (id, routine_id, exercise_id, order_index, kind) "
            + "VALUES (?, ?, ?, ?, 'STRENGTH')",
        UuidV7.generate(),
        routineId,
        exerciseId,
        (short) orderIndex);
  }

  /**
   * A {@code customName}-only entry: no {@code exerciseId}, so it looks up no history at all — its
   * whole prefill comes from the routine's own targets, per {@code
   * SessionDraftFactory#composeExercise}. {@code targetReps} not parsing as numeric exercises the
   * {@code repsLabel} branch of {@code SessionDraftFactory#composeSet}, which the history-only
   * fixtures elsewhere in this class never reach.
   */
  private void addCustomRoutineExerciseWithTargets(
      UUID routineId, String customName, int orderIndex, String targetReps, int targetRestSeconds) {
    jdbc.update(
        "INSERT INTO routine_exercises "
            + "(id, routine_id, custom_name, order_index, kind, target_reps, target_rest_seconds) "
            + "VALUES (?, ?, ?, ?, 'STRENGTH', ?, ?)",
        UuidV7.generate(),
        routineId,
        customName,
        (short) orderIndex,
        targetReps,
        (short) targetRestSeconds);
  }

  private void completeSessionAt(UUID user, UUID exerciseId, String weightKg) {
    completeSessionAt(
        user,
        exerciseId,
        weightKg,
        LocalDate.parse("2026-08-10"),
        Instant.parse("2026-08-10T12:00:00Z"));
  }

  private void completeSessionAt(
      UUID user, UUID exerciseId, String weightKg, LocalDate performedOn, Instant completedAt) {
    completeSessionAt(user, exerciseId, weightKg, null, null, null, performedOn, completedAt);
  }

  private void completeSessionAt(
      UUID user,
      UUID exerciseId,
      String weightKg,
      Short reps,
      Boolean perSide,
      Short restSeconds,
      LocalDate performedOn,
      Instant completedAt) {
    workoutSessionService.create(
        user,
        new CreateSessionRequest(
            UuidV7.generate(),
            performedOn,
            null,
            SessionStatus.COMPLETED,
            null,
            completedAt,
            null,
            null,
            null,
            null,
            null,
            List.of(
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
                    List.of(
                        new ExerciseSetFields(
                            UuidV7.generate(),
                            (short) 0,
                            SetType.WORKING,
                            reps,
                            null,
                            new BigDecimal(weightKg),
                            perSide,
                            null,
                            null,
                            null,
                            null,
                            null,
                            restSeconds,
                            null,
                            null))))),
        null);
  }

  @Test
  void should_draftPerSideSets_when_aDumbbellExerciseHasNoHistory() {
    // Given
    UUID user = insertUser("draft-dumbbell@example.com");
    UUID exercise = insertExercise("Dumbbell Draft Press");
    jdbc.update("UPDATE exercises SET equipment = 'dumbbell' WHERE id = ?", exercise);
    UUID routine = createRoutine(user);
    addRoutineExercise(routine, exercise, 0);

    // When
    WorkoutSessionResponse draft =
        workoutSessionService.draftFromRoutine(user, routine, null, false);

    // Then
    assertThat(draft.exercises())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.sets())
                  .singleElement()
                  .satisfies(
                      set -> {
                        assertThat(
                                jdbc.queryForObject(
                                    "SELECT per_side FROM exercise_sets WHERE id = ?",
                                    Boolean.class,
                                    set.id()))
                            .isTrue();
                        assertThat(set.perSide()).isTrue();
                      });
            });
  }

  @Test
  void should_writeTheRoutineIdColumn_when_draftingFromARoutine() {
    // given — no 2b write path sets routine_id, so this is the column's first writer
    UUID user = insertUser("draft-routine-id@example.com");
    UUID routineId = createRoutine(user);

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(user, routineId, null, false);

    // then — read by name through jdbc, not through the entity: ddl-auto validate confirms a named
    // column exists with a compatible type, not that the right field points at it
    entityManager.clear();
    UUID stored =
        jdbc.queryForObject(
            "SELECT routine_id FROM workout_sessions WHERE id = ?", UUID.class, drafted.id());
    assertThat(stored).isEqualTo(routineId);
    assertThat(drafted.routineId()).isEqualTo(routineId);
  }

  @Test
  void should_writeNothingAtAll_when_dryRunIsTrue() {
    // given
    UUID user = insertUser("draft-dry-run@example.com");
    UUID routineId = createRoutine(user);
    addRoutineExercise(routineId, insertExercise("Dry Run Squat"), 0);
    Integer before = jdbc.queryForObject("SELECT count(*) FROM workout_sessions", Integer.class);

    // when
    WorkoutSessionResponse preview =
        workoutSessionService.draftFromRoutine(user, routineId, null, true);

    // then — the response body of a dry run is indistinguishable from a real one, so the row count
    // is the only observation that can tell them apart
    Integer after = jdbc.queryForObject("SELECT count(*) FROM workout_sessions", Integer.class);
    assertThat(after).isEqualTo(before);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, preview.id()))
        .isZero();
    assertThat(preview.version()).isZero();
    assertThat(preview.updatedAt()).isNull();
    assertThat(preview.exercises()).isNotEmpty();
  }

  @Test
  void should_prefillFromTheLastCompletedSession_when_theExerciseHasHistory() {
    // given — two completed sessions at different weights, so "last" has something to be last
    // among; the earlier one is inserted first (and gets the earlier performed_on and the earlier
    // UUIDv7, so it would win too if the query's tie-break were wrong) and the prefill must still
    // land on the later one's weight
    UUID user = insertUser("draft-prefill@example.com");
    UUID exerciseId = insertExercise("Prefill Squat");
    completeSessionAt(
        user,
        exerciseId,
        "30.00",
        LocalDate.parse("2026-08-01"),
        Instant.parse("2026-08-01T12:00:00Z"));
    completeSessionAt(
        user,
        exerciseId,
        "40.00",
        LocalDate.parse("2026-08-10"),
        Instant.parse("2026-08-10T12:00:00Z"));
    UUID routineId = createRoutine(user);
    addRoutineExercise(routineId, exerciseId, 0);

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(user, routineId, null, false);

    // then — the later session's weight, not the earlier one's
    assertThat(drafted.exercises())
        .singleElement()
        .satisfies(
            exercise ->
                assertThat(exercise.sets())
                    .singleElement()
                    .satisfies(set -> assertThat(set.weightKg()).isEqualByComparingTo("40.00")));
  }

  @Test
  void should_refuse_when_theRoutineBelongsToAnotherUser() {
    // given
    UUID owner = insertUser("draft-owner@example.com");
    UUID stranger = insertUser("draft-stranger@example.com");
    UUID routineId = createRoutine(owner);

    // when, then
    assertThatThrownBy(
            () -> workoutSessionService.draftFromRoutine(stranger, routineId, null, false))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_draftAnEmptySession_when_theRoutineHasNoEntries() {
    // given
    UUID user = insertUser("draft-empty@example.com");
    UUID routineId = createRoutine(user);

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(user, routineId, null, false);

    // then
    assertThat(drafted.exercises()).isEmpty();
  }

  @Test
  void should_useTodayAndTheRoutinesPlace_when_theBodyIsAbsent() {
    // given
    UUID user = insertUser("draft-defaults@example.com");
    UUID placeId = insertPlace(user, "Outdoor");
    UUID routineId = createRoutineWithPlace(user, placeId);

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(user, routineId, null, false);

    // then — a literal date, not one recomputed with the same zone the production code is meant to
    // use: FROZEN sits at 23:30 UTC, so a production bug reading the system default zone instead of
    // UTC would very likely land on 2026-08-21, not this literal 2026-08-20
    assertThat(drafted.performedOn()).isEqualTo(LocalDate.parse("2026-08-20"));
    assertThat(drafted.placeId()).isEqualTo(placeId);
  }

  @Test
  void should_keepTheSuppliedId_when_theBodyNamesOne() {
    // given
    UUID user = insertUser("draft-supplied-id@example.com");
    UUID routineId = createRoutine(user);
    UUID suppliedId = UuidV7.generate();

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(
            user, routineId, new DraftSessionRequest(suppliedId, null, null, null), false);

    // then
    assertThat(drafted.id()).isEqualTo(suppliedId);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, suppliedId))
        .isEqualTo(1);
  }

  @Test
  void should_matchAFreshInsert_when_draftingARealSession() {
    // given — the fix this guards: routine_id used to be set in a second UPDATE after the insert,
    // which bumped version from 0 to 1 and moved updated_at past created_at.
    // RoutineDuplicateIT.java
    // pins the identical "a freshly inserted row's version starts at 0" invariant for a routine's
    // own copy route.
    UUID user = insertUser("draft-fresh-insert@example.com");
    UUID routineId = createRoutine(user);
    addRoutineExercise(routineId, insertExercise("Fresh Insert Row"), 0);

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(user, routineId, null, false);

    // then — read by name through jdbc, not through the entity, per CLAUDE.md's ddl-auto: validate
    // caveat: a mismapped @Column still passes schema validation
    entityManager.clear();
    Integer storedVersion =
        jdbc.queryForObject(
            "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, drafted.id());
    Timestamp createdAt =
        jdbc.queryForObject(
            "SELECT created_at FROM workout_sessions WHERE id = ?", Timestamp.class, drafted.id());
    Timestamp updatedAt =
        jdbc.queryForObject(
            "SELECT updated_at FROM workout_sessions WHERE id = ?", Timestamp.class, drafted.id());
    assertThat(storedVersion).isZero();
    assertThat(drafted.version()).isZero();
    assertThat(updatedAt).isEqualTo(createdAt);
    assertThat(drafted.updatedAt()).isEqualTo(createdAt.toInstant());
  }

  @Test
  void should_renumberOrderIndexDensely_when_previewingARoutineWithGaps() {
    // given — the routine's own order_index values are not dense (5, then 2): the real write path
    // renumbers through SessionExerciseResolver#inDenseOrderWithSets regardless of what the routine
    // itself stores, and spec §3.3 requires the dry-run preview to do the identical thing rather
    // than trust that the routine's own indices already happen to be dense
    UUID user = insertUser("draft-preview-gaps@example.com");
    UUID routineId = createRoutine(user);
    UUID firstExercise = insertExercise("Preview Gap First");
    UUID secondExercise = insertExercise("Preview Gap Second");
    addRoutineExercise(routineId, firstExercise, 5);
    addRoutineExercise(routineId, secondExercise, 2);

    // when
    WorkoutSessionResponse preview =
        workoutSessionService.draftFromRoutine(user, routineId, null, true);

    // then — sorted by the routine's own order (2 before 5), renumbered densely from zero
    assertThat(preview.exercises())
        .extracting(SessionExerciseResponse::exerciseId, SessionExerciseResponse::orderIndex)
        .containsExactly(tuple(secondExercise, (short) 0), tuple(firstExercise, (short) 1));
  }

  @Test
  void should_produceStructurallyIdenticalBodies_when_comparingDryRunAndRealDrafts() {
    // given — one exercise with two eligible history sets carrying distinct weight, reps, perSide
    // and restSeconds, and one customName-only entry whose targetReps is not numeric, so repsLabel
    // carries a value too. Every field previewSet's 14-argument positional mapping touches gets a
    // real, distinguishable value here — except rpm, rir and rpe, which SessionDraftFactory never
    // populates from a routine draft (spec §3.3 names only weightKg, reps, perSide and restSeconds
    // as carried from history), so all three stay null on every draft regardless of dryRun and a
    // transposition among exactly those three fields cannot be caught through this route.
    UUID user = insertUser("draft-parity@example.com");
    UUID exerciseId = insertExercise("Parity Squat");
    // One session, one exercise entry, two sets — both land in the same winning session, unlike
    // two separate completed sessions, where only the later session's own set would be eligible
    workoutSessionService.create(
        user,
        new CreateSessionRequest(
            UuidV7.generate(),
            LocalDate.parse("2026-08-10"),
            null,
            SessionStatus.COMPLETED,
            null,
            Instant.parse("2026-08-10T12:00:00Z"),
            null,
            null,
            null,
            null,
            null,
            List.of(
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
                    List.of(
                        new ExerciseSetFields(
                            UuidV7.generate(),
                            (short) 0,
                            SetType.WORKING,
                            (short) 12,
                            null,
                            new BigDecimal("40.00"),
                            false,
                            null,
                            null,
                            null,
                            null,
                            null,
                            (short) 60,
                            true,
                            null),
                        new ExerciseSetFields(
                            UuidV7.generate(),
                            (short) 1,
                            SetType.WORKING,
                            (short) 10,
                            null,
                            new BigDecimal("45.00"),
                            true,
                            null,
                            null,
                            null,
                            null,
                            null,
                            (short) 75,
                            true,
                            null))))),
        null);
    UUID routineId = createRoutine(user);
    addRoutineExercise(routineId, exerciseId, 0);
    addCustomRoutineExerciseWithTargets(routineId, "Curl variation", 1, "8-12", 45);
    UUID sessionId = UuidV7.generate();
    DraftSessionRequest body = new DraftSessionRequest(sessionId, null, null, null);

    // when — the same routine, drafted twice: once previewed, once actually written
    WorkoutSessionResponse preview =
        workoutSessionService.draftFromRoutine(user, routineId, body, true);
    WorkoutSessionResponse real =
        workoutSessionService.draftFromRoutine(user, routineId, body, false);

    // then — every field agrees except updatedAt (preview has none) and the exercise/set ids, which
    // are freshly minted on every call to SessionDraftFactory.compose regardless of dryRun
    assertThat(preview.version()).isZero();
    assertThat(real.version()).isZero();
    assertThat(comparable(preview)).isEqualTo(comparable(real));
  }

  /**
   * A numeric routine target reaches the session as a number; "8-12" reaches it as no target at
   * all, while the label still lands on the set's repsLabel exactly as it did before this column
   * existed. Null here means unjudgeable, never missed.
   */
  @Test
  void should_recordTheResolvedTarget_when_aSessionIsDraftedFromARoutine() {
    // given: one entry prescribing "10" and one prescribing "8-12"
    UUID userId = insertUser("targets-drafted@example.com");
    UUID routineId = routineWithTargets(userId, "10", "8-12");

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(userId, routineId, null, false);

    // then: the numeric target resolved; the range did not, and did not guess
    assertThat(drafted.exercises().get(0).targetReps()).isEqualTo((short) 10);
    assertThat(drafted.exercises().get(1).targetReps()).isNull();

    // and: the label is not lost — it still reaches the set, as it always did
    assertThat(drafted.exercises().get(1).sets().get(0).repsLabel()).isEqualTo("8-12");
  }

  /**
   * The whole prescription, from the routine row to the session's own columns: what this session
   * asked for, recorded once at composition so a later progression engine never has to re-read a
   * routine that may have been edited since.
   *
   * <p>Read back twice, per {@code SessionCreateIT#should_carryTheTargets_when_created}: by name
   * through jdbc, which is the only thing that catches two same-typed {@code smallint} columns
   * whose {@code @Column(name = …)} were swapped, and off the mapped {@link
   * WorkoutSessionResponse}, which is what proves {@link SessionMapper} carries them rather than
   * dropping one to MapStruct's unmapped-target WARN default.
   *
   * <p>{@code targetWeightKg} and {@code targetDurationSeconds} stay null on purpose: {@code
   * routine_exercises} carries neither column, so a session composed from a routine has neither
   * value to record. That is a gap in the routine template, not in the composition.
   */
  @Test
  void should_carryTheWholePrescription_when_draftingFromARoutine() {
    // given: one entry prescribing 4 x 10 with a 90 s rest, bodyweight, and paired with the
    // adjacent second entry — a key no neighbour shares is dangling, and
    // SupersetGroups.clearDangling
    // strips it on the write path, so a lone entry could not prove the key is carried at all
    UUID user = insertUser("draft-prescription@example.com");
    UUID routineId = createRoutine(user);
    UUID group = UuidV7.generate();
    addPrescribedRoutineExercise(
        routineId, "Weighted Pull-Up", 0, group, true, (short) 4, "10", (short) 90);
    addPrescribedRoutineExercise(
        routineId, "Ring Row", 1, group, true, (short) 4, "10", (short) 90);

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(user, routineId, null, false);

    // then: the mapped response carries every field the routine prescribed
    SessionExerciseResponse exercise = drafted.exercises().get(0);
    assertThat(exercise.targetSets()).isEqualTo((short) 4);
    assertThat(exercise.targetReps()).isEqualTo((short) 10);
    assertThat(exercise.targetRestSeconds()).isEqualTo((short) 90);
    assertThat(exercise.supersetGroup()).isEqualTo(group);
    assertThat(exercise.bodyweight()).isTrue();
    assertThat(exercise.targetWeightKg()).isNull();
    assertThat(exercise.targetDurationSeconds()).isNull();

    // and: the stored columns, read by name — an entity-level read would pass a swapped @Column
    entityManager.clear();
    assertThat(
            jdbc.queryForMap(
                """
                SELECT target_sets, target_reps, target_rest_seconds, target_weight_kg,
                       target_duration_seconds, superset_group, is_bodyweight
                FROM session_exercises WHERE id = ?
                """,
                exercise.id()))
        // Integer, not Short: queryForMap hands back pgjdbc's own object for the column, which is
        // an Integer for smallint — unlike queryForObject(…, Short.class), which converts
        .containsEntry("target_sets", 4)
        .containsEntry("target_reps", 10)
        .containsEntry("target_rest_seconds", 90)
        .containsEntry("target_weight_kg", null)
        .containsEntry("target_duration_seconds", null)
        .containsEntry("superset_group", group)
        .containsEntry("is_bodyweight", true);
  }

  /**
   * A routine that prescribes nothing composes a session that records nothing — five nulls, not
   * five zeroes. <b>A null target is unjudgeable, never missed</b>: the progression engine F-21
   * brings has to be able to tell "this set was under what it asked for" from "nothing was asked",
   * and a zero would read as the first.
   */
  @Test
  void should_leaveEveryTargetNull_when_theRoutinePrescribesNothing() {
    // given: an entry with no targets at all
    UUID user = insertUser("draft-no-prescription@example.com");
    UUID routineId = createRoutine(user);
    addRoutineExercise(routineId, insertExercise("Unprescribed Squat"), 0);

    // when
    WorkoutSessionResponse drafted =
        workoutSessionService.draftFromRoutine(user, routineId, null, false);

    // then
    SessionExerciseResponse exercise = drafted.exercises().get(0);
    assertThat(exercise.targetSets()).isNull();
    assertThat(exercise.targetReps()).isNull();
    assertThat(exercise.targetWeightKg()).isNull();
    assertThat(exercise.targetDurationSeconds()).isNull();
    assertThat(exercise.targetRestSeconds()).isNull();

    // and: the columns themselves are null, not defaulted to zero by the insert
    entityManager.clear();
    assertThat(
            jdbc.queryForMap(
                """
                SELECT target_sets, target_reps, target_weight_kg, target_duration_seconds,
                       target_rest_seconds
                FROM session_exercises WHERE id = ?
                """,
                exercise.id()))
        .containsOnlyKeys(
            "target_sets",
            "target_reps",
            "target_weight_kg",
            "target_duration_seconds",
            "target_rest_seconds")
        .containsValue(null)
        .allSatisfy((column, value) -> assertThat(value).isNull());
  }

  /**
   * A dry run must not lie about what the write it previews would store. {@code previewExercise}
   * built its {@link SessionExerciseResponse} positionally with {@code supersetGroup} hardcoded to
   * {@code null}, so the moment composition began carrying the routine's pairing onto the session,
   * the preview and the real draft disagreed about it — on the one route whose whole purpose is to
   * show the user the session before it exists.
   *
   * <p>Both halves are asserted: the pairing itself, which pins the value rather than only its
   * equality, and the field-by-field parity {@code
   * should_produceStructurallyIdenticalBodies_when_comparingDryRunAndRealDrafts} already uses —
   * {@link ComparableExercise} now carries the pairing, the flag and all five targets, so a future
   * field dropped on one path and not the other fails here too.
   */
  @Test
  void should_previewTheSamePairing_when_dryRunningADraftFromASupersettedRoutine() {
    // given: two adjacent entries sharing one superset key
    UUID user = insertUser("draft-preview-superset@example.com");
    UUID routineId = createRoutine(user);
    UUID group = UuidV7.generate();
    addPrescribedRoutineExercise(
        routineId, "Paired Press", 0, group, false, (short) 3, "8", (short) 45);
    addPrescribedRoutineExercise(
        routineId, "Paired Row", 1, group, true, (short) 3, "8", (short) 45);
    DraftSessionRequest body = new DraftSessionRequest(UuidV7.generate(), null, null, null);

    // when: the same routine, previewed and then actually written
    WorkoutSessionResponse preview =
        workoutSessionService.draftFromRoutine(user, routineId, body, true);
    WorkoutSessionResponse real =
        workoutSessionService.draftFromRoutine(user, routineId, body, false);

    // then: the preview reports the pairing the write stores, not a null it invented
    assertThat(preview.exercises())
        .extracting(SessionExerciseResponse::supersetGroup)
        .containsExactly(group, group);
    assertThat(real.exercises())
        .extracting(SessionExerciseResponse::supersetGroup)
        .containsExactly(group, group);
    assertThat(comparable(preview)).isEqualTo(comparable(real));
  }

  /**
   * The other half of the same honesty. A key no adjacent entry shares is <b>dangling</b>, and
   * {@link SupersetGroups#clearDangling} strips it on the write path — so a preview that reported
   * it would promise a pairing the write is about to discard.
   *
   * <p>Reachable, not hypothetical: {@code RoutineService.create} builds its children through
   * {@code RoutineExerciseReconciler.children}, which runs no adjacency pass at all, so a routine
   * created with two entries sharing a key across a gap keeps both keys stored.
   */
  @Test
  void should_previewNoPairing_when_theRoutinesKeyHasNoAdjacentPartner() {
    // given: one entry carrying a key nothing beside it shares
    UUID user = insertUser("draft-preview-dangling@example.com");
    UUID routineId = createRoutine(user);
    UUID group = UuidV7.generate();
    addPrescribedRoutineExercise(
        routineId, "Lone Press", 0, group, false, (short) 3, "8", (short) 45);
    DraftSessionRequest body = new DraftSessionRequest(UuidV7.generate(), null, null, null);

    // when
    WorkoutSessionResponse preview =
        workoutSessionService.draftFromRoutine(user, routineId, body, true);
    WorkoutSessionResponse real =
        workoutSessionService.draftFromRoutine(user, routineId, body, false);

    // then: both report no pairing, and the preview agrees with the write field for field
    assertThat(preview.exercises())
        .extracting(SessionExerciseResponse::supersetGroup)
        .containsExactly((UUID) null);
    assertThat(real.exercises())
        .extracting(SessionExerciseResponse::supersetGroup)
        .containsExactly((UUID) null);
    assertThat(comparable(preview)).isEqualTo(comparable(real));
  }

  /** Two entries, the first prescribing a numeric target and the second a range. */
  private UUID routineWithTargets(UUID owner, String firstTargetReps, String secondTargetReps) {
    UUID routineId = createRoutine(owner);
    addCustomRoutineExerciseWithTargets(routineId, "Numeric target", 0, firstTargetReps, 60);
    addCustomRoutineExerciseWithTargets(routineId, "Range target", 1, secondTargetReps, 60);
    return routineId;
  }

  /**
   * A routine row that predates the target-rest bound reaches the from-routine route through the
   * database, not through any request body, so the refusal has to come from the composed session.
   * The constraint drop is rolled back with the test's own transaction, which keeps this valid
   * before and after the migration that adds it.
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void should_answer400NamingTheRoutine_when_aLegacyRoutineHasNegativeTargetRest(boolean dryRun)
      throws Exception {
    // given
    UUID owner = insertUser("legacy-rest@example.com");
    UUID routine = createRoutine(owner);
    jdbc.execute(
        "ALTER TABLE routine_exercises DROP CONSTRAINT IF EXISTS chk_routine_exercises_target_rest");
    addCustomRoutineExerciseWithTargets(routine, "Bench", 0, "5", -1);

    // when / then
    mockMvc
        .perform(
            post("/api/v1/workout-sessions/from-routine/{id}", routine)
                .param("dryRun", String.valueOf(dryRun))
                .with(
                    authentication(
                        new UsernamePasswordAuthenticationToken(
                            new CurrentUser(owner, "probe@example.com", Role.USER),
                            null,
                            List.of()))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value(containsString("routine or session history")))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("exercises[0].targetRestSeconds")));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE user_id = ?", Long.class, owner))
        .isZero();
  }

  @Test
  void should_seedStartingWeight_when_routineEntryHasTargetWeightAndNoHistory() throws Exception {
    // given
    UUID user = insertUser("draft-starting-weight@example.com");
    UUID exerciseId = insertExercise("Starting Weight Press");
    UUID routineId = createRoutine(user);
    addRoutineExerciseWithStartingWeight(routineId, exerciseId, 0, new BigDecimal("40.00"));

    // when
    mockMvc
        .perform(
            post("/api/v1/workout-sessions/from-routine/{id}", routineId)
                .with(
                    authentication(
                        new UsernamePasswordAuthenticationToken(
                            new CurrentUser(user, "probe@example.com", Role.USER),
                            null,
                            List.of()))))
        .andExpect(status().isCreated());

    // then
    entityManager.clear();
    BigDecimal weight =
        jdbc.queryForObject(
            """
            SELECT s.weight_kg
            FROM exercise_sets s
            JOIN session_exercises se ON s.session_exercise_id = se.id
            JOIN workout_sessions ws ON se.session_id = ws.id
            WHERE ws.user_id = ?
            """,
            BigDecimal.class,
            user);
    assertThat(weight).isEqualByComparingTo("40.00");
  }

  private void addRoutineExerciseWithStartingWeight(
      UUID routineId, UUID exerciseId, int orderIndex, BigDecimal targetWeightKg) {
    jdbc.update(
        "INSERT INTO routine_exercises (id, routine_id, exercise_id, order_index, kind, target_weight_kg) "
            + "VALUES (?, ?, ?, ?, 'STRENGTH', ?)",
        UuidV7.generate(),
        routineId,
        exerciseId,
        (short) orderIndex,
        targetWeightKg);
  }

  /**
   * A {@code customName}-only entry carrying every field a routine can prescribe. Inserted through
   * jdbc rather than {@code RoutineService}, like every other fixture in this class: the routine
   * write path is another aggregate's, and this class is about what composition does with a row
   * once it exists.
   */
  private void addPrescribedRoutineExercise(
      UUID routineId,
      String customName,
      int orderIndex,
      UUID supersetGroup,
      boolean bodyweight,
      Short targetSets,
      String targetReps,
      Short targetRestSeconds) {
    jdbc.update(
        """
        INSERT INTO routine_exercises
          (id, routine_id, custom_name, order_index, kind, superset_group, is_bodyweight,
           target_sets, target_reps, target_rest_seconds)
        VALUES (?, ?, ?, ?, 'STRENGTH', ?, ?, ?, ?, ?)
        """,
        UuidV7.generate(),
        routineId,
        customName,
        (short) orderIndex,
        supersetGroup,
        bodyweight,
        targetSets,
        targetReps,
        targetRestSeconds);
  }

  private static ComparableSession comparable(WorkoutSessionResponse response) {
    return new ComparableSession(
        response.routineId(),
        response.performedOn(),
        response.placeId(),
        response.status(),
        response.startedAt(),
        response.completedAt(),
        response.durationSeconds(),
        response.perceivedEffort(),
        response.note(),
        response.version(),
        response.exercises().stream().map(SessionFromRoutineIT::comparable).toList());
  }

  private static ComparableExercise comparable(SessionExerciseResponse exercise) {
    return new ComparableExercise(
        exercise.exerciseId(),
        exercise.customName(),
        exercise.orderIndex(),
        exercise.kind(),
        exercise.supersetGroup(),
        exercise.bodyweight(),
        exercise.targetSets(),
        exercise.targetReps(),
        exercise.targetWeightKg(),
        exercise.targetDurationSeconds(),
        exercise.targetRestSeconds(),
        exercise.note(),
        exercise.sets().stream().map(SessionFromRoutineIT::comparable).toList());
  }

  private static ComparableSet comparable(ExerciseSetResponse set) {
    return new ComparableSet(
        set.setIndex(),
        set.setType(),
        set.reps(),
        set.repsLabel(),
        set.weightKg(),
        set.perSide(),
        set.durationSeconds(),
        set.distanceKm(),
        set.rpm(),
        set.rir(),
        set.rpe(),
        set.restSeconds(),
        set.completed(),
        set.note());
  }

  /**
   * The whole body a client would compare, minus {@code id}/{@code updatedAt} — {@code id} is
   * pinned equal by supplying the same {@link DraftSessionRequest#id()} to both calls, and {@code
   * updatedAt} is {@code null} on a dry run by contract (spec §3.5). Named field for field, not
   * positionally copied from {@link WorkoutSessionResponse}, so a swap in production code shows up
   * as a genuine inequality here rather than being carried through by accident.
   */
  private record ComparableSession(
      UUID routineId,
      LocalDate performedOn,
      UUID placeId,
      SessionStatus status,
      Instant startedAt,
      Instant completedAt,
      Integer durationSeconds,
      Short perceivedEffort,
      String note,
      int version,
      List<ComparableExercise> exercises) {}

  /**
   * The pairing, the flag and all five targets are compared too, not only the four fields this
   * record carried when composition populated nothing else: a dry run that reported a different
   * {@code supersetGroup} from the write it previews is exactly the defect {@code
   * should_previewTheSamePairing_when_dryRunningADraftFromASupersettedRoutine} was written for, and
   * a record that omits a field cannot catch it.
   */
  private record ComparableExercise(
      UUID exerciseId,
      String customName,
      short orderIndex,
      SessionExerciseKind kind,
      UUID supersetGroup,
      boolean bodyweight,
      Short targetSets,
      Short targetReps,
      BigDecimal targetWeightKg,
      Integer targetDurationSeconds,
      Short targetRestSeconds,
      String note,
      List<ComparableSet> sets) {}

  private record ComparableSet(
      short setIndex,
      SetType setType,
      Short reps,
      String repsLabel,
      BigDecimal weightKg,
      boolean perSide,
      Integer durationSeconds,
      BigDecimal distanceKm,
      Short rpm,
      BigDecimal rir,
      BigDecimal rpe,
      Short restSeconds,
      boolean completed,
      String note) {}
}
