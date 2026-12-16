package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.StagedWindow;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.PushResponse;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link MutationApplier#applyInOwnTransaction} against real rows, for the routine aggregate — the
 * routine mirror of {@code SessionSyncPushIT}, whose own javadoc carries the reasoning this class
 * does not repeat: a real {@code REQUIRES_NEW} commit through each conflict reason, proving it
 * returns rather than throwing {@code UnexpectedRollbackException}.
 *
 * <p>Deliberately not {@code @Transactional}, for the identical reason. Every row uses a fresh
 * {@link UuidV7#generate} id and a unique email, so leftover rows from one method cannot collide
 * with another's.
 */
class RoutineSyncPushIT extends AbstractIntegrationTest {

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
    // given: a live routine of the caller's own, at version 5
    UUID user = insertUser("push-version-mismatch");
    UUID routine = insertRoutine(user, 5, null);

    // when: the applier runs a real REQUIRES_NEW transaction and commits it
    MutationOutcome outcome = applier.applyInOwnTransaction(user, replaceMutation(routine, 1));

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
    UUID routine = UuidV7.generate();
    assertThat(syncService.push(user, createPushRequest(routine)).applied())
        .containsExactly(routine);

    // when: the device, knowing nothing of that, sends the same mutation again
    PushResponse replay = syncService.push(user, createPushRequest(routine));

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
  void should_reportTheStampVersion_when_aLostReplaceIsReplayed() {
    // given: a row at version 0 and an update the server applied, whose answer was lost
    UUID user = insertUser("push-replay-update");
    UUID routine = UuidV7.generate();
    syncService.push(user, createPushRequest(routine));
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "Push Day II");
    PushRequest update =
        new PushRequest(
            UuidV7.generate(),
            List.of(
                new MutationRequest(
                    SyncEntityType.ROUTINE,
                    SyncOperation.UPSERT,
                    routine,
                    0,
                    Instant.parse("2026-08-21T07:00:00Z"),
                    payload,
                    null)));
    assertThat(syncService.push(user, update).applied()).containsExactly(routine);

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
              assertThat(
                      objectMapper
                          .valueToTree(c.serverPayload())
                          .path("clientUpdatedAt")
                          .asString())
                  .isEqualTo("2026-08-21T07:00:00Z");
            });
  }

  @Test
  void should_commitAndReportDeleted_when_theOwnRowIsTombstoned() {
    // given: a routine the caller already deleted, its one exercise tombstoned with it — §3.4
    // exists so the user can choose restore-or-discard by seeing what was actually there, and an
    // empty exercise list here would be indistinguishable from a routine that never had any
    UUID user = insertUser("push-deleted");
    Instant deletedAt = Instant.parse("2026-08-20T00:00:00Z");
    UUID routine = insertRoutine(user, 3, deletedAt);
    insertRoutineExercise(routine, "Squat", deletedAt);

    // when
    MutationOutcome outcome = applier.applyInOwnTransaction(user, replaceMutation(routine, 1));

    // then: the tombstoned copy travels with the conflict, carrying the exercise it actually had
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(outcome.serverVersion()).isEqualTo(3);
    RoutineDetailResponse payload = (RoutineDetailResponse) outcome.serverPayload();
    assertThat(payload).isNotNull();
    assertThat(payload.exercises())
        .singleElement()
        .satisfies(exercise -> assertThat(exercise.customName()).isEqualTo("Squat"));
  }

  @Test
  void should_commitAndReportNotFound_when_theRowNeverExisted() {
    // given: an id that was never written
    UUID user = insertUser("push-not-found");
    UUID routine = UuidV7.generate();

    // when
    MutationOutcome outcome = applier.applyInOwnTransaction(user, deleteMutation(routine, 1));

    // then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.NOT_FOUND);
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
  }

  @Test
  void should_commitAndReportForbidden_when_theRowBelongsToAnotherUser() {
    // given: a live routine belonging to someone else
    UUID owner = insertUser("push-forbidden-owner");
    UUID stranger = insertUser("push-forbidden-stranger");
    UUID routine = insertRoutine(owner, 1, null);

    // when
    MutationOutcome outcome = applier.applyInOwnTransaction(stranger, replaceMutation(routine, 1));

    // then: no payload — that would be an existence oracle
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.FORBIDDEN);
    assertThat(outcome.serverPayload()).isNull();
  }

  // ===================================================================================
  // MALFORMED cases, each thrown from *inside* RoutineService's own @Transactional method
  // (unlike the handler's own requirePayload/requireBaseVersion/bind checks), so each one is
  // exactly the shape that poisoned the transaction before noRollbackFor was extended to
  // FieldViolationException.
  // ===================================================================================

  @Test
  void should_commitAndReportMalformed_when_theWriterRefusesABusinessRule() {
    // given: a live owned row, and a replacement violating BR-01 — an entry naming neither
    // exerciseId nor customName
    UUID user = insertUser("push-malformed-br01");
    UUID routine = insertRoutine(user, 1, null);
    ObjectNode entry = objectMapper.createObjectNode();
    entry.put("orderIndex", 0);
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "Push Day");
    payload.putArray("exercises").add(entry);
    Mutation mutation =
        new Mutation(
            SyncEntityType.ROUTINE,
            SyncOperation.UPSERT,
            routine,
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
    UUID routine = insertRoutine(user, 1, null);
    ObjectNode entry = objectMapper.createObjectNode();
    entry.put("id", UuidV7.generate().toString());
    entry.put("exerciseId", UuidV7.generate().toString());
    entry.put("orderIndex", 0);
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "Push Day");
    payload.putArray("exercises").add(entry);
    Mutation mutation =
        new Mutation(
            SyncEntityType.ROUTINE,
            SyncOperation.UPSERT,
            routine,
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
    UUID routine = insertRoutine(user, 1, null);
    Mutation mutation =
        new Mutation(
            SyncEntityType.ROUTINE,
            SyncOperation.UPSERT,
            routine,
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
   * The {@code create} branch's own {@code noRollbackFor} — verified by a committed transaction,
   * not only by reading. {@code baseVersion: null} routes through {@link
   * RoutineSyncHandler#create}, not {@code replace}, so this is a different call path than the
   * three MALFORMED cases above — and the part that proves no partial write: the aborted create
   * left no row behind at all.
   */
  @Test
  void should_commitAndReportMalformed_when_theCreateViolatesABusinessRule() {
    // given: a brand-new id — baseVersion:null asserts "this row is new" — with a payload
    // violating BR-01: an entry naming neither exerciseId nor customName
    UUID user = insertUser("push-malformed-create-br01");
    UUID routine = UuidV7.generate();
    ObjectNode entry = objectMapper.createObjectNode();
    entry.put("orderIndex", 0);
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("id", routine.toString());
    payload.put("name", "Push Day");
    payload.putArray("exercises").add(entry);
    Mutation mutation =
        new Mutation(
            SyncEntityType.ROUTINE,
            SyncOperation.UPSERT,
            routine,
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
        jdbc.queryForObject("SELECT count(*) FROM routines WHERE id = ?", Integer.class, routine);
    assertThat(count).isZero();
  }

  /**
   * The reversal: not {@code MALFORMED} but {@code APPLY_FAILED}, converging on {@code
   * VERSION_MISMATCH} once the loser's own retry sees the winner's committed row. {@link
   * StagedWindow} stages the interleaving deterministically — {@code SessionSyncPushIT}'s own
   * javadoc carries the mechanism this test shares.
   */
  @Test
  void should_reportApplyFailed_thenConvergeOnVersionMismatch_when_aCreateRacesForTheSameId() {
    // given: one user, and a first create for a brand-new routine id held open, uncommitted
    UUID user = insertUser("push-race");
    UUID routine = UuidV7.generate();
    PushResponse raceResponse;
    try (StagedWindow<Void> firstCreate =
        StagedWindow.open(
            transactions,
            jdbc,
            "the first create",
            () -> {
              insertRoutineWithId(routine, user, 0);
              return null;
            })) {
      // when: a second push for the same id arrives while the first is still uncommitted
      Future<PushResponse> arrival =
          firstCreate.meet(
              "the racing push", () -> syncService.push(user, createPushRequest(routine)));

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
    PushResponse retry = syncService.push(user, createPushRequest(routine));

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

  // ===================================================================================
  // Numeric bounds: a negative routine target is refused as MALFORMED before anything is
  // written, while zero and null are legal.
  // ===================================================================================

  @ParameterizedTest
  @ValueSource(strings = {"targetRestSeconds", "targetSets"})
  void should_commitMalformedAndWriteNothing_when_aNewRoutineHasANegativeTarget(String field) {
    // Given
    UUID user = insertUser("negative-new");
    UUID routine = UuidV7.generate();
    Mutation mutation = upsert(routine, null, payloadWith(field, -1));

    // When
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // Then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    assertThat(count("SELECT count(*) FROM routines WHERE id = ?", routine)).isZero();
    assertThat(count("SELECT count(*) FROM routine_exercises WHERE routine_id = ?", routine))
        .isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"targetRestSeconds", "targetSets"})
  void should_commitMalformedAndChangeNothing_when_anExistingRoutineIsReplacedWithANegative(
      String field) {
    // Given: a live routine at version 1 with one exercise whose rest is 90 seconds
    UUID user = insertUser("negative-replace");
    UUID routine = insertRoutine(user, 1, null);
    jdbc.update(
        "INSERT INTO routine_exercises (id, routine_id, custom_name, order_index,"
            + " target_rest_seconds) VALUES (?, ?, 'Squat', 0, 90)",
        UuidV7.generate(),
        routine);
    Mutation mutation = upsert(routine, 1, payloadWith(field, -1));

    // When
    MutationOutcome outcome = applier.applyInOwnTransaction(user, mutation);

    // Then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM routines WHERE id = ?", Integer.class, routine))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT target_rest_seconds FROM routine_exercises"
                    + " WHERE routine_id = ? AND deleted_at IS NULL",
                Short.class,
                routine))
        .isEqualTo((short) 90);
  }

  @ParameterizedTest
  @ValueSource(strings = {"targetRestSeconds", "targetSets"})
  void should_storeZeroAndNull_when_aRoutineTargetIsZeroOrAbsent(String field) {
    // Given: one new routine carrying 0 and, for the replacement, an explicit null
    UUID user = insertUser("zero-null");
    UUID created = UuidV7.generate();
    String column = field.equals("targetSets") ? "target_sets" : "target_rest_seconds";

    // When: created with zero
    MutationOutcome createOutcome =
        applier.applyInOwnTransaction(user, upsert(created, null, payloadWith(field, 0)));

    // Then
    assertThat(createOutcome.wasApplied()).isTrue();
    assertThat(storedTarget(column, created)).isEqualTo((short) 0);

    // When: replaced with an explicit null, at the version the create actually stored
    int version =
        jdbc.queryForObject("SELECT version FROM routines WHERE id = ?", Integer.class, created);
    MutationOutcome replaceOutcome =
        applier.applyInOwnTransaction(user, upsert(created, version, payloadWith(field, null)));

    // Then
    assertThat(replaceOutcome.wasApplied()).isTrue();
    assertThat(storedTarget(column, created)).isNull();
  }

  private ObjectNode payloadWith(String field, Integer value) {
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "Push");
    ObjectNode exercise = payload.putArray("exercises").addObject();
    exercise.put("customName", "Bench");
    if (value == null) {
      exercise.putNull(field);
    } else {
      exercise.put(field, value);
    }
    return payload;
  }

  private Short storedTarget(String column, UUID routine) {
    return jdbc.queryForObject(
        "SELECT " + column + " FROM routine_exercises WHERE routine_id = ? AND deleted_at IS NULL",
        Short.class,
        routine);
  }

  private int count(String sql, UUID id) {
    Integer count = jdbc.queryForObject(sql, Integer.class, id);
    return count == null ? 0 : count;
  }

  private Mutation upsert(UUID routine, Integer baseVersion, ObjectNode payload) {
    return new Mutation(
        SyncEntityType.ROUTINE,
        SyncOperation.UPSERT,
        routine,
        baseVersion,
        Instant.parse("2026-09-30T08:00:00Z"),
        payload,
        null);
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

  private UUID insertRoutine(UUID ownerId, int version, Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, version, deleted_at) VALUES (?, ?, ?, ?, ?)",
        id,
        ownerId,
        "Push Day",
        version,
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }

  /**
   * One exercise, tombstoned at exactly {@code deletedAt} — the same instant a root tombstoned by
   * {@link #insertRoutine}'s {@code deletedAt} argument carries, so {@code
   * assembleIncludingTombstoned}'s equality filter picks this row up as "removed by the same
   * delete" rather than excluding it as an earlier, unrelated tombstone.
   */
  private void insertRoutineExercise(UUID routineId, String customName, Instant deletedAt) {
    jdbc.update(
        "INSERT INTO routine_exercises (id, routine_id, custom_name, order_index, deleted_at) "
            + "VALUES (?, ?, ?, 0, ?)",
        UuidV7.generate(),
        routineId,
        customName,
        Timestamp.from(deletedAt));
  }

  /**
   * Unlike {@link #insertRoutine}, the id is the caller's — {@link StagedWindow}'s holder and the
   * arriving push must target the exact same, pre-chosen id for the PK collision to be real.
   */
  private void insertRoutineWithId(UUID id, UUID ownerId, int version) {
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, version) VALUES (?, ?, ?, ?)",
        id,
        ownerId,
        "Push Day",
        version);
  }

  private Mutation replaceMutation(UUID routineId, int baseVersion) {
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "Push Day, revised");
    return new Mutation(
        SyncEntityType.ROUTINE,
        SyncOperation.UPSERT,
        routineId,
        baseVersion,
        Instant.parse("2026-08-21T06:00:00Z"),
        payload,
        null);
  }

  private Mutation deleteMutation(UUID routineId, int baseVersion) {
    return new Mutation(
        SyncEntityType.ROUTINE,
        SyncOperation.DELETE,
        routineId,
        baseVersion,
        Instant.parse("2026-08-21T06:00:00Z"),
        null,
        null);
  }

  /**
   * A one-mutation push creating {@code routineId}, {@code baseVersion} null: "this row is new".
   */
  private PushRequest createPushRequest(UUID routineId) {
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "Push Day");
    MutationRequest mutation =
        new MutationRequest(
            SyncEntityType.ROUTINE,
            SyncOperation.UPSERT,
            routineId,
            null,
            Instant.parse("2026-08-21T06:00:00Z"),
            payload,
            null);
    return new PushRequest(UuidV7.generate(), List.of(mutation));
  }
}
