package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.FieldViolationException;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * The create path against real PostgreSQL.
 *
 * <p>Two things no unit test can reach, exactly as {@code RoutineCreateIT}'s own javadoc names for
 * its aggregate. The first is the constraint name: {@code SessionFieldWriter} translates {@code
 * workout_sessions_pkey} into a 409 and rethrows everything else, and a unit test can only feed it
 * the same string the service already holds — the assertion is circular, and would stay green if
 * PostgreSQL named the key something else entirely. The second is the schema: {@code
 * SessionFieldWriter} and {@link SessionExerciseReconciler}/{@link ExerciseSetReconciler} build all
 * three rows by hand, and a {@code NOT NULL} column one of them forgets is a runtime failure that
 * mocked repositories accept without complaint.
 *
 * <p>Not {@code @Transactional}: {@code WorkoutSessionService.create} is itself transactional and
 * commits inside the test method's own call, matching {@code RoutineCreateIT}, which reads this
 * aggregate's real rows back with a fresh {@code JdbcTemplate} query rather than through the
 * persistence context {@code SessionMappingIT} and {@code SessionExerciseReconcilerIT} share.
 */
class SessionCreateIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private JdbcTemplate jdbc;

  // Copied from RoutineCreateIT/SessionMappingIT — AbstractIntegrationTest supplies neither jdbc
  // nor this helper.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Create Probe");
    return id;
  }

  // session_exercises.exercise_id is a real FK to exercises, which has
  // chk_exercises_source CHECK (source IN ('FREE_EXERCISE_DB','USER')) — owner_id stays NULL, so
  // ExerciseRepository.findVisibleIds treats the row as everyone's to reference.
  private UUID insertCatalogueExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'FREE_EXERCISE_DB')",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  // workout_sessions.routine_id is a real FK to routines, so a minimal row is enough — no write
  // path in this package can create one, so it is inserted directly, as SessionFromRoutineIT
  // already does for the identical reason.
  private UUID createRoutine(UUID owner) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name) VALUES (?, ?, ?)", id, owner, "Push Day");
    return id;
  }

  @Test
  void should_storeTheSessionItsExercisesAndTheirSets_when_created() {
    // given: two exercises, three sets between them, and both the exercise order and one
    // exercise's set order sent out of sequence — the server renumbers both levels densely
    UUID owner = insertUser("session-create-happy@example.com");
    UUID catalogue = insertCatalogueExercise("Barbell Back Squat");
    UUID sessionId = UuidV7.generate();
    UUID benchId = UuidV7.generate();
    UUID squatId = UuidV7.generate();
    UUID benchSetId = UuidV7.generate();
    UUID squatSetOneId = UuidV7.generate();
    UUID squatSetTwoId = UuidV7.generate();

    // when: the second exercise sorts ahead of the first, and its second set sorts ahead of its
    // first
    WorkoutSessionResponse response =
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
                        null,
                        "Bench Press",
                        (short) 9,
                        List.of(set(benchSetId, (short) 0))),
                    exercise(
                        squatId,
                        catalogue,
                        null,
                        (short) 2,
                        List.of(set(squatSetTwoId, (short) 9), set(squatSetOneId, (short) 1))))),
            null);

    // then: the session row — a fresh version, and DRAFT because status was left absent
    Map<String, Object> session =
        jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", sessionId);
    assertThat(session.get("user_id")).isEqualTo(owner);
    assertThat(session.get("status")).isEqualTo("DRAFT");
    assertThat(session.get("version")).isEqualTo(0);

    // and: the exercises, stored in the server's dense order — squat first, bench second —
    // never the client's
    List<Map<String, Object>> exercises =
        jdbc.queryForList(
            "SELECT id, exercise_id, custom_name, order_index FROM session_exercises"
                + " WHERE session_id = ? ORDER BY order_index",
            sessionId);
    assertThat(exercises)
        .extracting(row -> row.get("id"), row -> ((Number) row.get("order_index")).shortValue())
        .containsExactly(tuple(squatId, (short) 0), tuple(benchId, (short) 1));
    assertThat(exercises.getFirst().get("exercise_id")).isEqualTo(catalogue);
    assertThat(exercises.getLast().get("custom_name")).isEqualTo("Bench Press");

    // and: squat's own two sets, stored in the server's dense order — the first set sent second
    List<Map<String, Object>> squatSets =
        jdbc.queryForList(
            "SELECT id, set_index FROM exercise_sets WHERE session_exercise_id = ?"
                + " ORDER BY set_index",
            squatId);
    assertThat(squatSets)
        .extracting(row -> row.get("id"), row -> ((Number) row.get("set_index")).shortValue())
        .containsExactly(tuple(squatSetOneId, (short) 0), tuple(squatSetTwoId, (short) 1));

    // and: the returned response pairs the first exercise with its own sets in the same dense
    // order — closing the gap between what is stored and what SessionMapper.toDetail hands back
    // for that one exercise; SessionReadIT closes the same gap for a second exercise, which this
    // test never asserts
    assertThat(response.exercises())
        .extracting(SessionExerciseResponse::id, SessionExerciseResponse::orderIndex)
        .containsExactly(tuple(squatId, (short) 0), tuple(benchId, (short) 1));
    assertThat(response.exercises().getFirst().sets())
        .extracting(ExerciseSetResponse::id, ExerciseSetResponse::setIndex)
        .containsExactly(tuple(squatSetOneId, (short) 0), tuple(squatSetTwoId, (short) 1));
  }

  @Test
  void should_refuseTheSecondCreate_when_thatIdIsAlreadyTaken() {
    // given: the same id twice, as a client retrying a request whose response it never saw
    UUID owner = insertUser("session-create-dup@example.com");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);

    // when / then: 409 rather than the advice's generic conflict — proof that the constant in
    // SessionFieldWriter is the name PostgreSQL and Hibernate really report
    assertThatThrownBy(() -> workoutSessionService.create(owner, minimal(sessionId), null))
        .isInstanceOf(DuplicateResourceException.class);
  }

  @Test
  void should_refuseThePayload_when_twoEntriesShareAChildId() {
    // given: the same exercise id on two entries — a real database, because a unit test's
    // mocked reconciler cannot reproduce what this actually does to the insert
    UUID owner = insertUser("session-create-dup-child@example.com");
    UUID sessionId = UuidV7.generate();
    UUID sharedId = UuidV7.generate();

    // when
    Throwable thrown =
        catchThrowable(
            () ->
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
                            exercise(sharedId, null, "Sled Push", (short) 0, List.of()),
                            exercise(sharedId, null, "Farmer Carry", (short) 1, List.of()))),
                    null));

    // then: a 400 naming the repeat, not the 409 a re-used primary key would otherwise answer
    assertThat(thrown)
        .isInstanceOf(FieldViolationException.class)
        .hasMessageContaining("exercises[1].id");

    // and: nothing was written at all — neither the session nor either exercise
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE session_id = ?",
                Integer.class,
                sessionId))
        .isZero();
  }

  /**
   * A set's effort rating reaches its own column and comes back in the scale it was written in.
   * Both halves matter: {@code rpe} is the one column on this table that no other test writes, so
   * without this the reconciler could stop carrying it and the whole suite would stay green — it
   * was confirmed to do exactly that before this test existed.
   */
  @Test
  void should_storeTheEffortRatingInItsOwnScale_when_aSetIsRatedInRpe() {
    // given: one set rated RPE 8.5, and one rated RIR 2.5 — never both on a row
    UUID owner = insertUser("session-create-effort@example.com");
    UUID sessionId = UuidV7.generate();
    // The session-exercise ENTRY id, not a catalogue exercise id — it is what the entry is
    // created with and what exercise_sets.session_exercise_id points at in the read-back below.
    UUID sessionExerciseId = UuidV7.generate();
    UUID rpeSetId = UuidV7.generate();
    UUID rirSetId = UuidV7.generate();

    // when
    WorkoutSessionResponse response =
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
                        sessionExerciseId,
                        null,
                        "Bench Press",
                        (short) 0,
                        List.of(
                            rated(rpeSetId, (short) 0, null, new BigDecimal("8.5")),
                            rated(rirSetId, (short) 1, new BigDecimal("2.5"), null))))),
            null);

    // then: each rating landed in its own column, with the other left null
    List<Map<String, Object>> sets =
        jdbc.queryForList(
            "SELECT rir, rpe FROM exercise_sets WHERE session_exercise_id = ? ORDER BY set_index",
            sessionExerciseId);
    assertThat((BigDecimal) sets.get(0).get("rpe")).isEqualByComparingTo("8.5");
    assertThat(sets.get(0).get("rir")).isNull();
    assertThat((BigDecimal) sets.get(1).get("rir")).isEqualByComparingTo("2.5");
    assertThat(sets.get(1).get("rpe")).isNull();

    // and: the response carries them back unconverted — a set keeps the scale it was logged in
    List<ExerciseSetResponse> returned = response.exercises().get(0).sets();
    assertThat(returned.get(0).rpe()).isEqualByComparingTo("8.5");
    assertThat(returned.get(0).rir()).isNull();
    assertThat(returned.get(1).rir()).isEqualByComparingTo("2.5");
    assertThat(returned.get(1).rpe()).isNull();
  }

  /** A set carrying exactly one of the two effort scales. */
  private static ExerciseSetFields rated(UUID id, Short setIndex, BigDecimal rir, BigDecimal rpe) {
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
        rir,
        rpe,
        null,
        null,
        null);
  }

  /**
   * Regression for the resolver dropping {@code bodyweight} and {@code supersetGroup}: {@code
   * SessionExerciseResolver#inDenseOrderWithSets} rebuilds every entry as a fresh record between
   * the request and {@code SessionExerciseReconciler#reconcile}, and a full rebuild that hardcodes
   * either field to {@code null} silently discards whatever the client sent — on this path, the
   * ONLY real create path, not a mocked or bypassed one. Two adjacent entries share the superset
   * key: {@code SupersetGroups.clearDangling} clears a key no neighbour shares, so a single
   * unpaired entry would prove nothing about whether the value survived reconciliation. Asserts
   * both the stored columns (by name, through jdbc) and the response {@code SessionMapper.toDetail}
   * returns, closing the mapper gap in the same test.
   */
  @Test
  void should_carryBodyweightAndSupersetGroup_when_created() {
    // given: two adjacent exercises sharing a superset key, the first marked bodyweight
    UUID owner = insertUser("session-create-bodyweight-superset@example.com");
    UUID sessionId = UuidV7.generate();
    UUID firstId = UuidV7.generate();
    UUID secondId = UuidV7.generate();
    UUID group = UuidV7.generate();

    // when
    WorkoutSessionResponse response =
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
                        List.of()))),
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

    // and: the mapped response carries the same values back — SessionMapper.toDetail is not
    // bypassed by reading straight from Postgres above
    assertThat(response.exercises())
        .extracting(
            SessionExerciseResponse::id,
            SessionExerciseResponse::bodyweight,
            SessionExerciseResponse::supersetGroup)
        .containsExactlyInAnyOrder(tuple(firstId, true, group), tuple(secondId, false, group));
  }

  /**
   * The session's own {@code target_*} columns — what this session asked for, recorded once at
   * composition and never read back from a routine that may have moved since (design §1). Read back
   * two ways, matching {@code
   * RoutineMappingIT#should_mapEachSmallintToItsOwnColumn_when_theChildIsStored}: by name through
   * jdbc, which a mocked-service controller test cannot reach and which a swapped {@code @Column}
   * name between two same-typed columns would still pass through an entity-level assertion; and off
   * the returned {@code WorkoutSessionResponse}, which is what proves {@link SessionMapper} carries
   * all five rather than silently dropping one to MapStruct's unmapped-target WARN default.
   */
  @Test
  void should_carryTheTargets_when_created() {
    // given: one exercise prescribing 3 x 8 at 80.50 kg, 45 s duration, 90 s rest
    UUID owner = insertUser("session-create-targets@example.com");
    UUID sessionId = UuidV7.generate();
    UUID entryId = UuidV7.generate();

    // when
    WorkoutSessionResponse response =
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
                    new SessionExerciseFields(
                        entryId,
                        null,
                        "Bench Press",
                        (short) 0,
                        SessionExerciseKind.STRENGTH,
                        null,
                        false,
                        (short) 3,
                        (short) 8,
                        null,
                        new BigDecimal("80.50"),
                        45,
                        (short) 90,
                        null,
                        List.of()))),
            null);

    // then: the stored columns carry all five, read by name through jdbc
    assertThat(
            jdbc.queryForObject(
                "SELECT target_sets FROM session_exercises WHERE id = ?", Short.class, entryId))
        .isEqualTo((short) 3);
    assertThat(
            jdbc.queryForObject(
                "SELECT target_reps FROM session_exercises WHERE id = ?", Short.class, entryId))
        .isEqualTo((short) 8);
    assertThat(
            jdbc.queryForObject(
                "SELECT target_weight_kg FROM session_exercises WHERE id = ?",
                BigDecimal.class,
                entryId))
        .isEqualByComparingTo(new BigDecimal("80.50"));
    assertThat(
            jdbc.queryForObject(
                "SELECT target_duration_seconds FROM session_exercises WHERE id = ?",
                Integer.class,
                entryId))
        .isEqualTo(45);
    assertThat(
            jdbc.queryForObject(
                "SELECT target_rest_seconds FROM session_exercises WHERE id = ?",
                Short.class,
                entryId))
        .isEqualTo((short) 90);

    // and: the mapped response carries the same values back — SessionMapper.toDetail is not
    // bypassed by reading straight from Postgres above
    assertThat(response.exercises())
        .extracting(
            SessionExerciseResponse::targetSets,
            SessionExerciseResponse::targetReps,
            SessionExerciseResponse::targetWeightKg,
            SessionExerciseResponse::targetDurationSeconds,
            SessionExerciseResponse::targetRestSeconds)
        .containsExactly(tuple((short) 3, (short) 8, new BigDecimal("80.50"), 45, (short) 90));
  }

  /**
   * The other half of {@link #should_carryTheTargets_when_created}, and the half a progression
   * engine depends on: a session logged straight into the app, with no routine behind it and no
   * targets in the payload, stores five nulls.
   *
   * <p><b>A null target is unjudgeable, never missed.</b> {@code smallint} columns with a {@code
   * DEFAULT} or a writer that helpfully substituted zero would make every such set look like a
   * failed prescription to F-21's engine, for a session that prescribed nothing at all. {@code
   * exercise(…)} is the same fixture every other test in this class logs with, so this pins the
   * ordinary case rather than a contrived one.
   */
  @Test
  void should_storeNoTargets_when_nothingWasPrescribed() {
    // given
    UUID owner = insertUser("session-create-no-targets@example.com");
    UUID sessionId = UuidV7.generate();
    UUID entryId = UuidV7.generate();

    // when
    WorkoutSessionResponse response =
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
                List.of(exercise(entryId, null, "Bench Press", (short) 0, List.of()))),
            null);

    // then: every target column is null, read by name
    Map<String, Object> stored =
        jdbc.queryForMap(
            """
            SELECT target_sets, target_reps, target_weight_kg, target_duration_seconds,
                   target_rest_seconds
            FROM session_exercises WHERE id = ?
            """,
            entryId);
    assertThat(stored).hasSize(5).allSatisfy((column, value) -> assertThat(value).isNull());

    // and: the mapped response says the same
    assertThat(response.exercises())
        .extracting(
            SessionExerciseResponse::targetSets,
            SessionExerciseResponse::targetReps,
            SessionExerciseResponse::targetWeightKg,
            SessionExerciseResponse::targetDurationSeconds,
            SessionExerciseResponse::targetRestSeconds)
        .containsExactly(tuple(null, null, null, null, null));
  }

  /**
   * The behaviour {@code SessionRoutineLinkResolver} exists for: a session composed offline from a
   * routine the caller owns carries the link from the moment it is created, both in the stored
   * column and in the response the client's outbox reconciles against.
   */
  @Test
  void should_storeTheRoutineLink_when_theCreatePayloadNamesTheCallersOwnRoutine() {
    // given: a routine the caller owns
    UUID owner = insertUser("session-create-routine-link@example.com");
    UUID routineId = createRoutine(owner);
    UUID sessionId = UuidV7.generate();

    // when: a session is created naming it — the shape the PWA pushes after composing offline
    WorkoutSessionResponse response =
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
                routineId,
                null,
                List.of()),
            null);

    // then: the response carries it
    assertThat(response.routineId()).isEqualTo(routineId);

    // and: so does the column
    assertThat(
            jdbc.queryForObject(
                "SELECT routine_id FROM workout_sessions WHERE id = ?", UUID.class, sessionId))
        .isEqualTo(routineId);
  }

  /**
   * A routine the caller cannot see — here, another user's — is refused as a field violation naming
   * {@code routineId}, not the 404 {@code RoutineTemplate#forOwner} raises: the session being
   * written exists and the fault is in the payload, exactly as an unresolvable {@code exerciseId}
   * is refused on this same route.
   */
  @Test
  void should_refuseTheCreate_when_theNamedRoutineIsAnotherUsers() {
    // given: a routine belonging to somebody else
    UUID owner = insertUser("session-create-routine-stranger-owner@example.com");
    UUID stranger = insertUser("session-create-routine-stranger@example.com");
    UUID strangersRoutine = createRoutine(stranger);
    UUID sessionId = UuidV7.generate();

    // when
    Throwable thrown =
        catchThrowable(
            () ->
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
                        strangersRoutine,
                        null,
                        List.of()),
                    null));

    // then: a field violation naming routineId, not the 404 the routine lookup raised
    assertThat(thrown)
        .isInstanceOf(FieldViolationException.class)
        .hasMessageContaining("routineId");

    // and: nothing was written
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isZero();
  }

  /**
   * The link is provenance, written once at create and never touched by a later replace — {@link
   * CreateSessionRequest}'s own javadoc argues why {@link ReplaceSessionRequest} carries no such
   * field at all. This proves it end to end: a full replacement, including one that could not
   * possibly name a routine, leaves the column exactly as create left it.
   */
  @Test
  void should_keepTheRoutineLink_when_theSessionIsLaterReplaced() {
    // given: a session created with a link
    UUID owner = insertUser("session-create-routine-survives-replace@example.com");
    UUID routineId = createRoutine(owner);
    UUID sessionId = UuidV7.generate();
    WorkoutSessionResponse created =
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
                routineId,
                null,
                List.of()),
            null);

    // when: it is replaced by a payload that cannot name a routine at all
    workoutSessionService.replace(
        owner,
        sessionId,
        created.version(),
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

    // then: the link survives — it is provenance, and an offline edit must not blank it
    assertThat(
            jdbc.queryForObject(
                "SELECT routine_id FROM workout_sessions WHERE id = ?", UUID.class, sessionId))
        .isEqualTo(routineId);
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
