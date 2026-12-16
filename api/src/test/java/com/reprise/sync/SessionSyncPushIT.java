package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.StagedWindow;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.PushResponse;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link MutationApplier#applyInOwnTransaction} against real rows, for the session aggregate — the
 * empirical check task 7's round-1 review ran by hand: drive a real {@code REQUIRES_NEW} commit
 * through each conflict reason and prove it returns rather than throwing. {@code
 * UnexpectedRollbackException} at the commit is exactly the failure mode this class exists to catch
 * — a mock never runs a real commit, so {@code SessionSyncHandlerTest} could not have caught it,
 * and did not.
 *
 * <p>Deliberately not {@code @Transactional}: the point is a real commit, and a test-owned
 * transaction wrapping the call would hide a rollback-only mark behind its own rollback at the end
 * of the test rather than at {@link MutationApplier}'s own commit. Every row uses a fresh {@link
 * UuidV7#generate} id and a unique email, so leftover rows from one method cannot collide with
 * another's.
 */
class SessionSyncPushIT extends AbstractIntegrationTest {

  @Autowired private MutationApplier applier;
  @Autowired private SyncService syncService;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private TransactionTemplate transactions;

  @BeforeEach
  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_commitAndReportVersionMismatch_when_theBaseVersionIsStale() {
    // given: a live session of the caller's own, at version 5
    UUID user = insertUser("push-version-mismatch");
    UUID session = insertSession(user, 5, null);

    // when: the applier runs a real REQUIRES_NEW transaction and commits it
    MutationOutcome outcome = applier.applyInOwnTransaction(user, replaceMutation(session, 1));

    // then: the commit succeeds — it does not throw UnexpectedRollbackException — and reports the
    // real server version and payload, not an APPLY_FAILED that lost both
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(5);
    assertThat(outcome.serverPayload()).isNotNull();
  }

  @Test
  void should_nameTheWriteTheServerCopyCameFrom_when_anAppliedPushIsSentAgain() {
    // given: a create the server applied, whose answer never reached the device
    UUID user = insertUser("push-replay");
    UUID session = UuidV7.generate();
    assertThat(syncService.push(user, createPushRequest(session)).applied())
        .containsExactly(session);

    // when: the device, knowing nothing of that, sends the same mutation again
    PushResponse replay = syncService.push(user, createPushRequest(session));

    // then: still a mismatch, and the server copy carries the stamp of the write it holds — the
    // one fact that lets the device see its own earlier push rather than someone else's edit
    assertThat(replay.conflicts())
        .singleElement()
        .satisfies(
            c -> {
              assertThat(c.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              // a create leaves the row at 0: what the device counts "one write past no row" from
              assertThat(c.serverVersion()).isZero();
              assertThat(
                      objectMapper
                          .valueToTree(c.serverPayload())
                          .path("clientUpdatedAt")
                          .asString())
                  .isEqualTo("2026-08-21T06:00:00Z");
            });
  }

  @Test
  void should_keepTheRowAndNameItsCreate_when_aDeleteArrivesWithoutABaseVersion() {
    // given: a create the server applied, and a delete the device queued while that create was
    // still in flight -- so the delete never learned a version and carries none
    UUID user = insertUser("push-delete-unversioned");
    UUID session = UuidV7.generate();
    syncService.push(user, createPushRequest(session));
    PushRequest delete =
        new PushRequest(
            UuidV7.generate(),
            List.of(
                new MutationRequest(
                    SyncEntityType.WORKOUT_SESSION,
                    SyncOperation.DELETE,
                    session,
                    null,
                    Instant.parse("2026-08-21T07:00:00Z"),
                    null,
                    null)));

    // when
    PushResponse response = syncService.push(user, delete);

    // then: not MALFORMED, which would dead-letter the delete and leave the row on every device.
    // A mismatch at version 0 carrying the create's stamp is what the device recognises as its
    // own create, and it resends the delete at that version.
    assertThat(response.conflicts())
        .singleElement()
        .satisfies(
            c -> {
              assertThat(c.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              assertThat(c.serverVersion()).isZero();
              assertThat(
                      objectMapper
                          .valueToTree(c.serverPayload())
                          .path("clientUpdatedAt")
                          .asString())
                  .isEqualTo("2026-08-21T06:00:00Z");
            });
  }

  @Test
  void should_reportTheStampMutationId_when_aLostReplaceIsReplayed() {
    // given: a row at version 0 and an update the server applied, whose answer was lost
    UUID user = insertUser("push-replay-update");
    UUID session = UuidV7.generate();
    syncService.push(user, createPushRequest(session));
    UUID mutationId = UuidV7.generate();
    ObjectNode envelope = objectMapper.createObjectNode();
    envelope.put("entityType", "WORKOUT_SESSION");
    envelope.put("operation", "UPSERT");
    envelope.put("entityId", session.toString());
    envelope.put("baseVersion", 0);
    envelope.put("clientUpdatedAt", "2026-08-21T07:00:00Z");
    envelope.put("mutationId", mutationId.toString());
    envelope.putObject("payload").put("performedOn", "2026-08-22");
    PushRequest update =
        new PushRequest(
            UuidV7.generate(), List.of(objectMapper.treeToValue(envelope, MutationRequest.class)));
    assertThat(syncService.push(user, update).applied()).containsExactly(session);

    // when: the same update arrives again
    PushResponse replay = syncService.push(user, update);

    // then: the forced increment and the dirty row's own move the version by two, and the
    // stamp names the resulting version so the device can recognise its earlier write.
    assertThat(replay.conflicts())
        .singleElement()
        .satisfies(
            c -> {
              assertThat(c.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              assertThat(c.serverVersion()).isEqualTo(2);
              assertThat(objectMapper.valueToTree(c).path("stampVersion").intValue())
                  .isEqualTo(c.serverVersion());
              assertThat(objectMapper.valueToTree(c).path("stampMutationId").asString())
                  .isEqualTo(mutationId.toString());
              assertThat(
                      objectMapper
                          .valueToTree(c.serverPayload())
                          .path("clientUpdatedAt")
                          .asString())
                  .isEqualTo("2026-08-21T07:00:00Z");
            });
    assertThat(jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", session))
        .containsEntry("version", 2)
        .containsEntry("client_stamp_version", 2)
        .containsEntry("client_mutation_id", mutationId);
  }

  @Test
  void should_commitAndReportDeleted_when_theOwnRowIsTombstoned() {
    // given: a session the caller already deleted, its one exercise and that exercise's one set
    // tombstoned with it — §3.4 exists so the user can choose restore-or-discard by seeing what
    // was actually there, and an empty exercise list here would be indistinguishable from a
    // session that never logged anything
    UUID user = insertUser("push-deleted");
    Instant deletedAt = Instant.parse("2026-08-20T00:00:00Z");
    UUID session = insertSession(user, 3, deletedAt);
    UUID exercise = insertSessionExercise(session, "Squat", deletedAt);
    insertExerciseSet(exercise, deletedAt);

    // when
    MutationOutcome outcome = applier.applyInOwnTransaction(user, replaceMutation(session, 1));

    // then: the tombstoned copy travels with the conflict, carrying the exercise and set it
    // actually had
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(outcome.serverVersion()).isEqualTo(3);
    WorkoutSessionResponse payload = (WorkoutSessionResponse) outcome.serverPayload();
    assertThat(payload).isNotNull();
    assertThat(payload.exercises())
        .singleElement()
        .satisfies(
            e -> {
              assertThat(e.customName()).isEqualTo("Squat");
              assertThat(e.sets()).isNotEmpty();
            });
  }

  @Test
  void should_commitAndReportNotFound_when_theRowNeverExisted() {
    // given: an id that was never written
    UUID user = insertUser("push-not-found");
    UUID session = UuidV7.generate();

    // when
    MutationOutcome outcome = applier.applyInOwnTransaction(user, deleteMutation(session, 1));

    // then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.NOT_FOUND);
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
  }

  @Test
  void should_commitAndReportForbidden_when_theRowBelongsToAnotherUser() {
    // given: a live session belonging to someone else
    UUID owner = insertUser("push-forbidden-owner");
    UUID stranger = insertUser("push-forbidden-stranger");
    UUID session = insertSession(owner, 1, null);

    // when
    MutationOutcome outcome = applier.applyInOwnTransaction(stranger, replaceMutation(session, 1));

    // then: no payload — that would be an existence oracle
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.FORBIDDEN);
    assertThat(outcome.serverPayload()).isNull();
  }

  // ===================================================================================
  // Round 2 — MALFORMED cases 3, 4 and 6, each thrown from *inside* WorkoutSessionService's
  // own @Transactional method (unlike the handler's own requirePayload/requireBaseVersion/bind
  // checks), so each one is exactly the shape that poisoned the transaction before
  // noRollbackFor was extended to BusinessRuleException and FieldViolationException.
  // ===================================================================================

  @Test
  void should_commitAndReportMalformed_when_theWriterRefusesABusinessRule() {
    // given: a live owned row, and a replacement violating BR-02 — COMPLETED with no completedAt
    UUID user = insertUser("push-malformed-br02");
    UUID session = insertSession(user, 1, null);
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-21");
    payload.put("status", "COMPLETED");
    Mutation mutation =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION,
            SyncOperation.UPSERT,
            session,
            1,
            Instant.parse("2026-08-21T06:00:00Z"),
            payload,
            null);

    // when: the applier runs a real REQUIRES_NEW transaction and commits it
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // then: the commit succeeds rather than throwing UnexpectedRollbackException
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
  }

  @Test
  void should_commitAndReportMalformed_when_anExerciseIdIsNotVisible() {
    // given: a live owned row, and a replacement naming an exercise id that names nothing real
    UUID user = insertUser("push-malformed-visibility");
    UUID session = insertSession(user, 1, null);
    ObjectNode entry = objectMapper.createObjectNode();
    entry.put("id", UuidV7.generate().toString());
    entry.put("exerciseId", UuidV7.generate().toString());
    entry.put("orderIndex", 0);
    entry.put("kind", "STRENGTH");
    entry.putArray("sets");
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-21");
    payload.putArray("exercises").add(entry);
    Mutation mutation =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION,
            SyncOperation.UPSERT,
            session,
            1,
            Instant.parse("2026-08-21T06:00:00Z"),
            payload,
            null);

    // when
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
  }

  @Test
  void should_commitAndReportMalformed_when_thePayloadWillNotBind() {
    // given: a live owned row, and an array where the replacement object is expected
    UUID user = insertUser("push-malformed-bind");
    UUID session = insertSession(user, 1, null);
    Mutation mutation =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION,
            SyncOperation.UPSERT,
            session,
            1,
            Instant.parse("2026-08-21T06:00:00Z"),
            objectMapper.createArrayNode(),
            null);

    // when
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
  }

  /**
   * The {@code create} branch's own {@code noRollbackFor} — round 2 verified it by reading, not by
   * any committed transaction in this suite. {@code baseVersion: null} routes through {@link
   * SessionSyncHandler#create}, not {@code replace}, so this is a different call path than the
   * three MALFORMED cases above.
   */
  @Test
  void should_commitAndReportMalformed_when_theCreateViolatesABusinessRule() {
    // given: a brand-new id — baseVersion:null asserts "this row is new" — with a payload
    // violating BR-02: COMPLETED with no completedAt
    UUID user = insertUser("push-malformed-create-br02");
    UUID session = UuidV7.generate();
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-21");
    payload.put("status", "COMPLETED");
    Mutation mutation =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION,
            SyncOperation.UPSERT,
            session,
            null,
            Instant.parse("2026-08-21T06:00:00Z"),
            payload,
            null);

    // when: the applier runs a real REQUIRES_NEW transaction and commits it
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // then: the commit succeeds rather than throwing UnexpectedRollbackException, and — the part
    // that proves no partial write — the aborted create left no row behind at all
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, session);
    assertThat(count).isZero();
  }

  /**
   * Case 7, and the reversal it proves: not {@code MALFORMED} but {@code APPLY_FAILED}, converging
   * on {@code VERSION_MISMATCH} once the loser's own retry sees the winner's committed row.
   *
   * <p>{@link StagedWindow} stages the interleaving deterministically rather than hoping two
   * threads happen to overlap: a first create for the id is held open, uncommitted, inside the
   * window. Under READ COMMITTED the arriving {@link SyncService#push} cannot see that uncommitted
   * row, so its own pre-write {@code findById} passes exactly as the design argues it would — and
   * the arrival then meets {@code workout_sessions_pkey} at its own insert instead, blocked on the
   * exact lock the held transaction holds, confirmed by {@code pg_blocking_pids} before {@link
   * StagedWindow#meet} returns. Releasing the window lets the held create commit and the arrival's
   * insert fail with a genuine {@code DataIntegrityViolationException} — a real collision, not a
   * simulated one, and one that happens on every run rather than most of them.
   */
  @Test
  void should_reportApplyFailed_thenConvergeOnVersionMismatch_when_aCreateRacesForTheSameId() {
    // given: one user, and a first create for a brand-new session id held open, uncommitted
    UUID user = insertUser("push-race");
    UUID session = UuidV7.generate();
    PushResponse raceResponse;
    try (StagedWindow<Void> firstCreate =
        StagedWindow.open(
            transactions,
            jdbc,
            "the first create",
            () -> {
              insertSessionWithId(session, user, 0);
              return null;
            })) {
      // when: a second push for the same id arrives while the first is still uncommitted
      Future<PushResponse> arrival =
          firstCreate.meet(
              "the racing push", () -> syncService.push(user, createPushRequest(session)));

      firstCreate.release();
      raceResponse = StagedWindow.await(arrival);
    }

    // then: the loser is reported APPLY_FAILED, not MALFORMED — spec §3.3, the race is transient,
    // and MALFORMED would tell the client to discard a create that exists nowhere but its own
    // device
    assertThat(raceResponse.applied()).isEmpty();
    assertThat(raceResponse.conflicts())
        .singleElement()
        .satisfies(c -> assertThat(c.reason()).isEqualTo(ConflictReason.APPLY_FAILED));

    // when: the loser's device retries the identical push — no threads needed, findById now finds
    // the winner's committed row
    PushResponse retry = syncService.push(user, createPushRequest(session));

    // then: converges — the answer is VERSION_MISMATCH with the winner's copy, the whole reason
    // the classification was reversed
    assertThat(retry.applied()).isEmpty();
    assertThat(retry.conflicts())
        .singleElement()
        .satisfies(
            c -> {
              assertThat(c.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              assertThat(c.serverPayload()).isNotNull();
            });
  }

  /**
   * {@code SessionSyncEnvelope#applyEnvelope(CreateSessionRequest, Mutation)} must pass {@code
   * routineId} through unchanged, exactly as it does every other payload field — {@code note},
   * {@code place}, and so on. This is the route that matters most for it: a session composed
   * offline from a routine reaches the server through a push, not through {@code POST
   * /workout-sessions}, which has no network to be reached over. A hand-written positional
   * reconstruction of a twelve-component record is exactly the place a field can be silently
   * dropped without any test noticing — which is what had actually happened until this test was
   * added.
   */
  @Test
  void should_storeTheRoutineLink_when_theCreatePushPayloadNamesTheCallersOwnRoutine() {
    // given: a routine the caller owns, and a CREATE mutation whose payload names it
    UUID user = insertUser("push-create-routine-link");
    UUID routineId = insertRoutine(user);
    UUID session = UuidV7.generate();
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-21");
    payload.put("routineId", routineId.toString());
    Mutation mutation =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION,
            SyncOperation.UPSERT,
            session,
            null,
            Instant.parse("2026-08-21T06:00:00Z"),
            payload,
            null);

    // when: the applier runs a real REQUIRES_NEW transaction and commits it
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // then: applied, and the column carries the link
    assertThat(outcome.wasApplied()).isTrue();
    assertThat(
            jdbc.queryForObject(
                "SELECT routine_id FROM workout_sessions WHERE id = ?", UUID.class, session))
        .isEqualTo(routineId);
  }

  // ===================================================================================
  // Numeric bounds: a negative training number is refused as MALFORMED before anything is
  // written, while zero and null are legal. Each case names the payload level, the field and the
  // value a negative takes for that column's type.
  // ===================================================================================

  static Stream<Arguments> negativeCases() {
    BigDecimal negativeKm = new BigDecimal("-0.001");
    return Stream.of(
        Arguments.of("ROOT", "durationSeconds", -1),
        Arguments.of("SET", "reps", -1),
        Arguments.of("SET", "durationSeconds", -1),
        Arguments.of("SET", "distanceKm", negativeKm),
        Arguments.of("SET", "rpm", -1),
        Arguments.of("SET", "restSeconds", -1),
        Arguments.of("EXERCISE", "targetSets", -1),
        Arguments.of("EXERCISE", "targetReps", -1),
        Arguments.of("EXERCISE", "targetDurationSeconds", -1),
        Arguments.of("EXERCISE", "targetRestSeconds", -1));
  }

  static Stream<Arguments> zeroAndNullCases() {
    return Stream.concat(
            negativeCases(),
            Stream.of(
                Arguments.of("SET", "weightKg", -1),
                Arguments.of("EXERCISE", "targetWeightKg", -1)))
        .flatMap(
            a -> {
              Object level = a.get()[0];
              Object field = a.get()[1];
              return Stream.of(Arguments.of(level, field, 0), Arguments.of(level, field, null));
            });
  }

  @ParameterizedTest(name = "{0}.{1} = {2}")
  @MethodSource("negativeCases")
  void should_commitMalformedAndWriteNothing_when_aNewSessionHasANegativeValue(
      String level, String field, Number value) {
    // Given
    UUID user = insertUser("negative-new");
    UUID session = UuidV7.generate();
    Mutation mutation = upsert(session, null, payloadWith(level, field, value));

    // When
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // Then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    assertThat(count("SELECT count(*) FROM workout_sessions WHERE id = ?", session)).isZero();
    assertThat(count("SELECT count(*) FROM session_exercises WHERE session_id = ?", session))
        .isZero();
  }

  @ParameterizedTest(name = "{0}.{1} = {2}")
  @MethodSource("negativeCases")
  void should_commitMalformedAndChangeNothing_when_anExistingSessionIsReplacedWithANegative(
      String level, String field, Number value) {
    // Given: a live session at version 1 with one exercise holding one set of 5 reps
    UUID user = insertUser("negative-replace");
    UUID session = insertSession(user, 1, null);
    UUID exercise = insertLiveExercise(session);
    insertLiveSet(exercise, 5);
    Mutation mutation = upsert(session, 1, payloadWith(level, field, value));

    // When
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // Then: refused, and the version, the original set and the exercise are all untouched
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, session))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT reps FROM exercise_sets WHERE session_exercise_id = ? AND deleted_at IS NULL",
                Short.class,
                exercise))
        .isEqualTo((short) 5);
    assertThat(
            count(
                "SELECT count(*) FROM session_exercises WHERE session_id = ? AND deleted_at IS NULL",
                session))
        .isEqualTo(1);
  }

  @ParameterizedTest(name = "{0}.{1} = {2}")
  @MethodSource("zeroAndNullCases")
  void should_storeZeroOrNull_when_aNewSessionCarriesIt(String level, String field, Number value) {
    // Given
    UUID user = insertUser("zero-new");
    UUID session = UuidV7.generate();
    Mutation mutation = upsert(session, null, payloadWith(level, field, value));

    // When
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // Then
    assertThat(outcome.wasApplied()).isTrue();
    assertStored(level, field, session, value);
  }

  @ParameterizedTest(name = "{0}.{1} = {2}")
  @MethodSource("zeroAndNullCases")
  void should_storeZeroOrNull_when_anExistingSessionIsReplacedWithIt(
      String level, String field, Number value) {
    // Given
    UUID user = insertUser("zero-replace");
    UUID session = insertSession(user, 1, null);
    Mutation mutation = upsert(session, 1, payloadWith(level, field, value));

    // When
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // Then
    assertThat(outcome.wasApplied()).isTrue();
    assertStored(level, field, session, value);
  }

  @Test
  void should_refuseTheBadMutationAndApplyItsNeighbour_when_oneBatchMixesBoth() {
    // Given: a push whose first mutation carries a negative and whose second is valid
    UUID user = insertUser("negative-batch");
    UUID bad = UuidV7.generate();
    UUID good = UuidV7.generate();
    PushRequest request =
        new PushRequest(
            UuidV7.generate(),
            List.of(
                pushMutation(bad, payloadWith("SET", "reps", -1)),
                pushMutation(good, payloadWith("SET", "reps", 0))));

    // When
    PushResponse response = syncService.push(user, request);

    // Then
    assertThat(response.applied()).containsExactly(good);
    assertThat(response.conflicts())
        .singleElement()
        .satisfies(
            c -> {
              assertThat(c.entityId()).isEqualTo(bad);
              assertThat(c.reason()).isEqualTo(ConflictReason.MALFORMED);
            });
    assertThat(count("SELECT count(*) FROM workout_sessions WHERE id = ?", bad)).isZero();
    assertThat(count("SELECT count(*) FROM session_exercises WHERE session_id = ?", bad)).isZero();
    assertThat(count("SELECT count(*) FROM workout_sessions WHERE id = ?", good)).isEqualTo(1);
  }

  static Stream<Arguments> unstorableDecimals() {
    return Stream.of(
        Arguments.of("SET", "weightKg", new BigDecimal("20.251")),
        Arguments.of("SET", "weightKg", new BigDecimal("-20.251")),
        Arguments.of("SET", "weightKg", new BigDecimal("10000")),
        Arguments.of("EXERCISE", "targetWeightKg", new BigDecimal("-9999.999")),
        Arguments.of("EXERCISE", "targetWeightKg", new BigDecimal("-10000")),
        Arguments.of("SET", "distanceKm", new BigDecimal("0.0001")),
        Arguments.of("SET", "distanceKm", new BigDecimal("1000")));
  }

  @ParameterizedTest(name = "{0}.{1} = {2}")
  @MethodSource("unstorableDecimals")
  void should_commitMalformedAndWriteNothing_when_decimalCannotBeStored(
      String level, String field, BigDecimal value) {
    // Given
    UUID user = insertUser("decimal-new");
    UUID session = UuidV7.generate();

    // When
    MutationOutcome outcome =
        applier.applyInOwnTransaction(
            user, upsert(session, null, payloadWith(level, field, value)));

    // Then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    assertThat(count("SELECT count(*) FROM workout_sessions WHERE id = ?", session)).isZero();
    assertThat(count("SELECT count(*) FROM session_exercises WHERE session_id = ?", session))
        .isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM exercise_sets", Integer.class)).isZero();
  }

  @ParameterizedTest(name = "{0}.{1} = {2}")
  @MethodSource("unstorableDecimals")
  void
      should_commitMalformedAndChangeNothing_when_anExistingSessionIsReplacedWithAnUnstorableDecimal(
          String level, String field, BigDecimal value) {
    // Given: a live session at version 1 with one exercise holding one set of 5 reps
    UUID user = insertUser("decimal-replace");
    UUID session = insertSession(user, 1, null);
    UUID exercise = insertLiveExercise(session);
    insertLiveSet(exercise, 5);

    // When
    MutationOutcome outcome =
        applier.applyInOwnTransaction(user, upsert(session, 1, payloadWith(level, field, value)));

    // Then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, session))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT reps FROM exercise_sets WHERE session_exercise_id = ? AND deleted_at IS NULL",
                Short.class,
                exercise))
        .isEqualTo((short) 5);
    assertThat(
            count(
                "SELECT count(*) FROM session_exercises WHERE session_id = ? AND deleted_at IS NULL",
                session))
        .isEqualTo(1);
  }

  static Stream<Arguments> storableDecimals() {
    return Stream.of(
        Arguments.of("SET", "weightKg", "weight_kg", "9999.99"),
        Arguments.of("SET", "weightKg", "weight_kg", "-9999.99"),
        Arguments.of("EXERCISE", "targetWeightKg", "target_weight_kg", "9999.99"),
        Arguments.of("EXERCISE", "targetWeightKg", "target_weight_kg", "-9999.99"),
        Arguments.of("SET", "distanceKm", "distance_km", "999.999"));
  }

  @ParameterizedTest(name = "{0}.{1} = {3}")
  @MethodSource("storableDecimals")
  void should_readExactBoundaryByColumn_when_aDecimalPushApplies(
      String level, String field, String column, String text) {
    // Given
    UUID user = insertUser("decimal-boundary");
    UUID session = UuidV7.generate();
    BigDecimal value = new BigDecimal(text);

    // When
    MutationOutcome outcome =
        applier.applyInOwnTransaction(
            user, upsert(session, null, payloadWith(level, field, value)));

    // Then
    assertThat(outcome.wasApplied()).isTrue();
    String sql =
        level.equals("EXERCISE")
            ? "SELECT " + column + " FROM session_exercises WHERE session_id = ?"
            : "SELECT s."
                + column
                + " FROM exercise_sets s JOIN session_exercises e"
                + " ON e.id = s.session_exercise_id WHERE e.session_id = ?";
    assertThat(jdbc.queryForObject(sql, BigDecimal.class, session)).isEqualByComparingTo(value);
  }

  @ParameterizedTest(name = "{0}.{1} = {3}")
  @MethodSource("storableDecimals")
  void should_readExactBoundaryByColumn_when_aDecimalReplaceApplies(
      String level, String field, String column, String text) {
    // Given
    UUID user = insertUser("decimal-boundary-replace");
    UUID session = insertSession(user, 1, null);
    BigDecimal value = new BigDecimal(text);

    // When
    MutationOutcome outcome =
        applier.applyInOwnTransaction(user, upsert(session, 1, payloadWith(level, field, value)));

    // Then
    assertThat(outcome.wasApplied()).isTrue();
    String sql =
        level.equals("EXERCISE")
            ? "SELECT "
                + column
                + " FROM session_exercises WHERE session_id = ? AND deleted_at IS NULL"
            : "SELECT s."
                + column
                + " FROM exercise_sets s JOIN session_exercises e"
                + " ON e.id = s.session_exercise_id WHERE e.session_id = ? AND s.deleted_at IS NULL";
    assertThat(jdbc.queryForObject(sql, BigDecimal.class, session)).isEqualByComparingTo(value);
  }

  private ObjectNode payloadWith(String level, String field, Number value) {
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-09-30");
    ObjectNode target = payload;
    if (!level.equals("ROOT")) {
      ObjectNode exercise = payload.putArray("exercises").addObject();
      exercise.put("customName", "Bench");
      target = exercise;
      if (level.equals("SET")) {
        target = exercise.putArray("sets").addObject();
      }
    }
    if (value == null) {
      target.putNull(field);
    } else {
      target.set(field, objectMapper.valueToTree(value));
    }
    return payload;
  }

  private void assertStored(String level, String field, UUID session, Number expected) {
    String column = field.replaceAll("([A-Z])", "_$1").toLowerCase();
    String sql =
        switch (level) {
          case "ROOT" -> "SELECT " + column + " FROM workout_sessions WHERE id = ?";
          case "EXERCISE" ->
              "SELECT "
                  + column
                  + " FROM session_exercises WHERE session_id = ? AND deleted_at IS NULL";
          default ->
              "SELECT es."
                  + column
                  + " FROM exercise_sets es JOIN session_exercises se"
                  + " ON se.id = es.session_exercise_id"
                  + " WHERE se.session_id = ? AND es.deleted_at IS NULL";
        };
    Object stored = jdbc.queryForObject(sql, Object.class, session);
    if (expected == null) {
      assertThat(stored).isNull();
    } else {
      assertThat(((Number) stored).doubleValue()).isZero();
    }
  }

  private int count(String sql, UUID id) {
    Integer count = jdbc.queryForObject(sql, Integer.class, id);
    return count == null ? 0 : count;
  }

  private Mutation upsert(UUID session, Integer baseVersion, ObjectNode payload) {
    return new Mutation(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.UPSERT,
        session,
        baseVersion,
        Instant.parse("2026-09-30T08:00:00Z"),
        payload,
        null);
  }

  private MutationRequest pushMutation(UUID session, ObjectNode payload) {
    return new MutationRequest(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.UPSERT,
        session,
        null,
        Instant.parse("2026-09-30T08:00:00Z"),
        payload,
        null);
  }

  private UUID insertLiveExercise(UUID sessionId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, custom_name, order_index, kind) "
            + "VALUES (?, ?, 'Squat', 0, 'STRENGTH')",
        id,
        sessionId);
    return id;
  }

  private void insertLiveSet(UUID sessionExerciseId, int reps) {
    jdbc.update(
        "INSERT INTO exercise_sets (id, session_exercise_id, set_index, reps) "
            + "VALUES (?, ?, 0, ?)",
        UuidV7.generate(),
        sessionExerciseId,
        reps);
  }

  private UUID insertUser(String prefix) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail(prefix),
        "$2a$12$notarealhash",
        "Sync Push Probe");
    return id;
  }

  // workout_sessions.routine_id is a real FK to routines, so a minimal row is enough — no write
  // path in this package can create one, as SessionFromRoutineIT and SessionCreateIT already note
  // for the identical reason.
  private UUID insertRoutine(UUID ownerId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, "Push Day");
    return id;
  }

  private UUID insertSession(UUID userId, int version, Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version, deleted_at) "
            + "VALUES (?, ?, ?, 'DRAFT', ?, ?)",
        id,
        userId,
        LocalDate.of(2026, 8, 20),
        version,
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }

  /**
   * One exercise, tombstoned at exactly {@code deletedAt} — the same instant a root tombstoned by
   * {@link #insertSession}'s {@code deletedAt} argument carries, so {@code
   * assembleIncludingTombstoned}'s equality filter picks this row up as "removed by the same
   * delete" rather than excluding it as an earlier, unrelated tombstone.
   */
  private UUID insertSessionExercise(UUID sessionId, String customName, Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises "
            + "(id, session_id, custom_name, order_index, kind, deleted_at) "
            + "VALUES (?, ?, ?, 0, 'STRENGTH', ?)",
        id,
        sessionId,
        customName,
        Timestamp.from(deletedAt));
    return id;
  }

  /** One set beneath {@code sessionExerciseId}, tombstoned at the same instant as its parent. */
  private void insertExerciseSet(UUID sessionExerciseId, Instant deletedAt) {
    jdbc.update(
        "INSERT INTO exercise_sets (id, session_exercise_id, set_index, deleted_at) "
            + "VALUES (?, ?, 0, ?)",
        UuidV7.generate(),
        sessionExerciseId,
        Timestamp.from(deletedAt));
  }

  /**
   * Unlike {@link #insertSession}, the id is the caller's — {@link StagedWindow}'s holder and the
   * arriving push must target the exact same, pre-chosen id for the PK collision to be real.
   */
  private void insertSessionWithId(UUID id, UUID userId, int version) {
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version) "
            + "VALUES (?, ?, ?, 'DRAFT', ?)",
        id,
        userId,
        LocalDate.of(2026, 8, 20),
        version);
  }

  private Mutation replaceMutation(UUID sessionId, int baseVersion) {
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-21");
    return new Mutation(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.UPSERT,
        sessionId,
        baseVersion,
        Instant.parse("2026-08-21T06:00:00Z"),
        payload,
        null);
  }

  private Mutation deleteMutation(UUID sessionId, int baseVersion) {
    return new Mutation(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.DELETE,
        sessionId,
        baseVersion,
        Instant.parse("2026-08-21T06:00:00Z"),
        null,
        null);
  }

  /**
   * A one-mutation push creating {@code sessionId}, {@code baseVersion} null: "this row is new".
   */
  private PushRequest createPushRequest(UUID sessionId) {
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-21");
    MutationRequest mutation =
        new MutationRequest(
            SyncEntityType.WORKOUT_SESSION,
            SyncOperation.UPSERT,
            sessionId,
            null,
            Instant.parse("2026-08-21T06:00:00Z"),
            payload,
            null);
    return new PushRequest(UuidV7.generate(), List.of(mutation));
  }
}
