package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.PullResponse;
import com.reprise.sync.dto.response.PushResponse;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The whole protocol end to end against real rows: a batch goes up through {@link SyncService}, the
 * rows it wrote come back down through {@link PullAssembler}, and every claim below is checked in
 * the table rather than in the response that reports it.
 *
 * <p><b>Deliberately not {@code @Transactional}</b>, for the reason {@code SessionSyncPushIT}'s own
 * javadoc gives: {@link MutationApplier} runs each mutation in {@code REQUIRES_NEW}, which suspends
 * a test-owned transaction and commits on its own, so a rollback at the end of the test would not
 * undo the writes anyway — it would only hide them from the assertions. Cleanup is therefore
 * explicit.
 *
 * <p><b>{@code TRUNCATE users CASCADE} runs before and after every test</b>, as {@code
 * RoutineApiIT} does. It is not tidiness alone: one PostgreSQL container serves the whole suite,
 * several classes on this branch state that their rows deliberately outlive them, and a catalogue
 * exercise — {@code owner_id IS NULL} — is visible to <em>every</em> user by {@code
 * ExerciseRepository.VISIBLE_TO_USER}. Without the truncate, a first-ever pull for a brand-new user
 * would carry however many catalogue rows earlier classes happened to leave behind, ordered ahead
 * of this class's own session because they are older, and "the pushed session is the one thing on
 * the page" would be true or false depending on which test classes ran first.
 */
class SyncRoundTripIT extends AbstractIntegrationTest {

  private static final Instant CLIENT_TIME = Instant.parse("2026-08-21T06:00:00Z");
  private static final String PERFORMED_ON = "2026-08-21";

  @Autowired private SyncService syncService;
  @Autowired private PullAssembler pullAssembler;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;

  private UUID user;

  @BeforeEach
  void emptyTheSystemAndAdmitAUser() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    user = insertUser();
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_reachTheClient_when_aSessionIsPushedThenPulled() {
    // given: a session logged offline, with one exercise and one set beneath it
    UUID sessionId = UuidV7.generate();

    // when: pushed
    PushResponse push = syncService.push(user, batchOf(create(sessionId)));

    // then: applied, with nothing refused
    assertThat(push.applied()).containsExactly(sessionId);
    assertThat(push.conflicts()).isEmpty();

    // when: the client pulls from no position at all — its first ever sync
    PullResponse pull =
        pullAssembler.pull(user, null, 50, false, EnumSet.allOf(SyncEntityType.class));

    // then: the whole aggregate arrives, children included — the unit of the feed is the root,
    // so a session whose sets did not travel with it would be useless to the device. entityType
    // is declared on the change itself, and the payload's own fields deserialise straight back
    // into the same response type a client not yet reading entityType would still parse them as.
    assertThat(pull.changes())
        .singleElement()
        .satisfies(
            change -> {
              assertThat(change.entityType()).isEqualTo(SyncEntityType.WORKOUT_SESSION);
              WorkoutSessionResponse session =
                  objectMapper.convertValue(change.fields(), WorkoutSessionResponse.class);
              assertThat(session.id()).isEqualTo(sessionId);
              assertThat(session.performedOn()).isEqualTo(LocalDate.parse(PERFORMED_ON));
              assertThat(session.exercises())
                  .singleElement()
                  .satisfies(
                      exercise -> {
                        assertThat(exercise.customName()).isEqualTo("Back Squat");
                        assertThat(exercise.sets())
                            .singleElement()
                            .satisfies(set -> assertThat(set.reps()).isEqualTo((short) 5));
                      });
            });
    assertThat(pull.deletions()).isEmpty();
    assertThat(pull.hasMore()).isFalse();

    // and: the cursor advanced off "no position at all" into a real version-3 position. It is not
    // asserted to be past the session: the row was stamped inside the last five seconds, so the
    // lag horizon wins and re-serves it — PullAssembler's whole point, and harmless to a client
    // keyed on (id, version).
    InstantPosition next = CursorCodec.decodeInstant(pull.nextCursor());
    assertThat(next.updatedAt()).isAfter(Instant.EPOCH);
  }

  /**
   * Spec §3.1. The batch is not a transaction, and the number is the one the contract names: {@code
   * PushRequest.MAX_MUTATIONS} is 500, so this is the largest batch a client may legally send with
   * the worst placement of the single failure — in the middle, with 250 applied writes behind it
   * and 249 in front.
   *
   * <p>The row count is the assertion that matters. A response saying 499 applied and a table
   * holding none of them is exactly the failure this test exists to catch, and only one of the two
   * is visible in the response.
   */
  @Test
  void should_leaveTheOther499Durable_when_oneMutationInABatchConflicts() {
    // given: a row already at version 5, and 500 mutations of which number 250 names it with a
    // stale baseVersion
    UUID stale = insertSession(user, 5, null);
    List<MutationRequest> mutations = new ArrayList<>();
    List<UUID> creates = new ArrayList<>();
    for (int index = 0; index < PushRequest.MAX_MUTATIONS; index++) {
      if (index == 249) {
        mutations.add(replace(stale, 1));
      } else {
        UUID fresh = UuidV7.generate();
        creates.add(fresh);
        mutations.add(create(fresh));
      }
    }

    // when: pushed as one batch
    PushResponse push = syncService.push(user, new PushRequest(UuidV7.generate(), mutations));

    // then: one conflict, and every other mutation applied — not 500 failures behind the first
    assertThat(push.applied())
        .hasSize(PushRequest.MAX_MUTATIONS - 1)
        .containsExactlyElementsOf(creates);
    assertThat(push.conflicts())
        .singleElement()
        .satisfies(
            conflict -> {
              assertThat(conflict.entityId()).isEqualTo(stale);
              assertThat(conflict.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              assertThat(conflict.serverVersion()).isEqualTo(5);
            });

    // and: the 499 are in the table, counted there rather than trusted from the response
    assertThat(sessionCount()).isEqualTo(PushRequest.MAX_MUTATIONS);
  }

  /**
   * Spec §3.4. A tombstoned row is never silently resurrected — and "writes nothing" is a claim
   * about the table, so it is read from the table: {@code updated_at} through JDBC before and
   * after, by column name, not through the entity or the response that would report it.
   */
  @Test
  void should_reportDeletedAndWriteNothing_when_upsertingATombstonedRow() {
    // given: a session deleted server-side, and an offline edit that never learned of it
    Instant deletedAt = Instant.parse("2026-08-20T00:00:00Z");
    UUID sessionId = insertSession(user, 3, deletedAt);
    Instant before = updatedAt(sessionId);

    // when
    PushResponse push = syncService.push(user, batchOf(replace(sessionId, 3)));

    // then: refused as DELETED, carrying the tombstoned copy so the user can choose
    assertThat(push.applied()).isEmpty();
    assertThat(push.conflicts())
        .singleElement()
        .satisfies(
            conflict -> {
              assertThat(conflict.reason()).isEqualTo(ConflictReason.DELETED);
              assertThat(conflict.serverVersion()).isEqualTo(3);
              assertThat(conflict.serverPayload()).isNotNull();
            });

    // and: the row is untouched — same version, same deleted_at, same updated_at
    assertThat(updatedAt(sessionId)).isEqualTo(before);
    assertThat(version(sessionId)).isEqualTo(3);
    assertThat(deletedAt(sessionId)).isEqualTo(deletedAt);
  }

  /**
   * Spec §3.2. {@code baseVersion: null} asserts "this row is new". When it is not, the assertion
   * is refused rather than treated as an overwrite — otherwise a client that lost its local version
   * would silently clobber whatever the server holds.
   */
  @Test
  void should_conflict_when_baseVersionIsNullAndTheRowExists() {
    // given: a live row of the caller's own at version 2, and a create claiming its id
    UUID sessionId = insertSession(user, 2, null);
    Instant before = updatedAt(sessionId);

    // when
    PushResponse push = syncService.push(user, batchOf(create(sessionId)));

    // then: VERSION_MISMATCH with the server's own copy inline, which is the resolvable answer to
    // "this id is already taken"
    assertThat(push.applied()).isEmpty();
    assertThat(push.conflicts())
        .singleElement()
        .satisfies(
            conflict -> {
              assertThat(conflict.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              assertThat(conflict.serverVersion()).isEqualTo(2);
              assertThat(conflict.serverPayload()).isNotNull();
            });

    // and: the server row is untouched, read back through JDBC
    assertThat(updatedAt(sessionId)).isEqualTo(before);
    assertThat(version(sessionId)).isEqualTo(2);
    assertThat(sessionCount()).isOne();
  }

  /**
   * The one failure shape {@code noRollbackFor} cannot help with, and therefore the one that proves
   * {@link MutationApplier}'s {@code REQUIRES_NEW} is load-bearing rather than decorative.
   *
   * <p>Every conflict {@code SessionSyncHandler} raises deliberately travels as an exception the
   * writer's own {@code @Transactional(noRollbackFor = …)} names, so none of them marks a
   * transaction rollback-only. A limit the database enforces and no rule above it does is
   * different: a new session whose set reuses the id of a set another session already holds. {@code
   * SessionPayloadRules.requireDistinctIds} looks only inside one payload, and the set reconciler
   * looks up stored sets only under the session's own exercises, so nothing finds the other row;
   * the insert reaches PostgreSQL and the primary key aborts the transaction at the flush. After
   * that, no annotation can recover it.
   *
   * <p><b>This is the poison's fourth spelling, and the pattern is the point.</b> It was {@code
   * perceivedEffort: 99} until {@code SessionSyncHandler.bind} began validating — sub-project 3's
   * review — at which point {@code @Min(1) @Max(10)} refused it {@code MALFORMED} before a
   * statement was issued. It was then {@code rir: 99}, until a review gave {@code rir} the
   * {@code @DecimalMin}/{@code @DecimalMax} bound {@code chk_sets_rir} always deserved, for exactly
   * the reason this test's old poison illustrates: reaching the CHECK is reported {@code
   * APPLY_FAILED}, which a client's outbox retries forever. It was then a {@code weightKg} of
   * {@code 99999.99}, overflowing {@code numeric(6,2)}, until sub-project 26 gave {@link
   * ExerciseSetFields#weightKg()} its {@code @Digits} bound. Every time a database rule acquires a
   * request-level mirror, this test needs a new value that has none — and that is the healthy
   * direction of travel, not a maintenance burden. The isolation {@code REQUIRES_NEW} buys has to
   * hold for whatever the database refuses and nothing above it does, which is precisely what a
   * future migration adds.
   *
   * <p>In one shared transaction the whole batch would be lost with it — the two good creates
   * either side included. In its own transaction only that mutation is, reported as {@code
   * APPLY_FAILED}. Falsified by inlining the applier's work into {@link SyncService#push} inside an
   * outer {@code TransactionTemplate}, which makes this test fail with {@code
   * UnexpectedRollbackException} instead.
   */
  @Test
  void should_applyTheRestOfTheBatch_when_oneMutationAbortsItsTransactionAtTheDatabase() {
    // given: three creates, the middle one reusing the first one's set id, which nothing above
    // the database refuses
    UUID first = UuidV7.generate();
    UUID poison = UuidV7.generate();
    UUID last = UuidV7.generate();
    UUID sharedSetId = UuidV7.generate();

    // when: pushed as one batch
    PushResponse push =
        syncService.push(
            user,
            new PushRequest(
                UuidV7.generate(),
                List.of(create(first, sharedSetId), create(poison, sharedSetId), create(last))));

    // then: the batch returns rather than failing, and only the poisoned mutation is refused
    assertThat(push.applied()).containsExactly(first, last);
    assertThat(push.conflicts())
        .singleElement()
        .satisfies(
            conflict -> {
              assertThat(conflict.entityId()).isEqualTo(poison);
              assertThat(conflict.reason()).isEqualTo(ConflictReason.APPLY_FAILED);
              assertThat(conflict.serverVersion()).isNull();
              assertThat(conflict.serverPayload()).isNull();
            });

    // and: the two good rows are durable, and the poisoned one left nothing behind
    assertThat(sessionCount()).isEqualTo(2);
    assertThat(exists(poison)).isFalse();
  }

  // ===================================================================================
  // Fixtures
  // ===================================================================================

  private PushRequest batchOf(MutationRequest mutation) {
    return new PushRequest(UuidV7.generate(), List.of(mutation));
  }

  /** A create: {@code baseVersion} null asserts the row is new. One exercise, one set. */
  private MutationRequest create(UUID sessionId) {
    return create(sessionId, UuidV7.generate());
  }

  /** The same create, its one set carrying the id given. */
  private MutationRequest create(UUID sessionId, UUID setId) {
    return new MutationRequest(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.UPSERT,
        sessionId,
        null,
        CLIENT_TIME,
        sessionPayload(setId),
        null);
  }

  private MutationRequest replace(UUID sessionId, int baseVersion) {
    return new MutationRequest(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.UPSERT,
        sessionId,
        baseVersion,
        CLIENT_TIME,
        sessionPayload(UuidV7.generate()),
        null);
  }

  private ObjectNode sessionPayload(UUID setId) {
    ObjectNode set = objectMapper.createObjectNode();
    set.put("id", setId.toString());
    set.put("setIndex", 0);
    set.put("reps", 5);

    ObjectNode exercise = objectMapper.createObjectNode();
    exercise.put("id", UuidV7.generate().toString());
    exercise.put("customName", "Back Squat");
    exercise.put("orderIndex", 0);
    exercise.put("kind", "STRENGTH");
    exercise.putArray("sets").add(set);

    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", PERFORMED_ON);
    payload.putArray("exercises").add(exercise);
    return payload;
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail("sync-round-trip"),
        "$2a$12$notarealhash",
        "Sync Round Trip Probe");
    return id;
  }

  private UUID insertSession(UUID userId, int version, Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version, deleted_at) "
            + "VALUES (?, ?, ?, 'DRAFT', ?, ?)",
        id,
        userId,
        LocalDate.parse(PERFORMED_ON),
        version,
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }

  private Instant updatedAt(UUID sessionId) {
    return instantColumn("updated_at", sessionId);
  }

  private Instant deletedAt(UUID sessionId) {
    return instantColumn("deleted_at", sessionId);
  }

  /** By column name through JDBC — never through the entity, which would read its own cache. */
  private Instant instantColumn(String column, UUID sessionId) {
    Timestamp stamp =
        jdbc.queryForObject(
            "SELECT " + column + " FROM workout_sessions WHERE id = ?", Timestamp.class, sessionId);
    return stamp == null ? null : stamp.toInstant();
  }

  private int version(UUID sessionId) {
    Integer version =
        jdbc.queryForObject(
            "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
    return version == null ? -1 : version;
  }

  private boolean exists(UUID sessionId) {
    Integer rows =
        jdbc.queryForObject(
            "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
    return rows != null && rows > 0;
  }

  private int sessionCount() {
    Integer rows =
        jdbc.queryForObject(
            "SELECT count(*) FROM workout_sessions WHERE user_id = ?", Integer.class, user);
    return rows == null ? 0 : rows;
  }
}
