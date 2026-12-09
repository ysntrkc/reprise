package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.StagedWindow;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.sync.dto.response.PullResponse;

import tools.jackson.databind.ObjectMapper;

/**
 * Spec §4.1, and the design's own words: the most important test on this branch, because it is the
 * only claim in the feed that cannot be observed from a single response.
 *
 * <p>{@code updated_at} is stamped when a row is written, not when its transaction commits. So two
 * transactions can commit in the opposite order to the one they were stamped in, and a client that
 * advanced its watermark to the pull's own {@code serverTime} would step straight over the one that
 * committed late — permanently, since nothing will ever move that row's {@code updated_at} again.
 * {@link PullAssembler#LAG} is the answer: the cursor is rewound to {@code serverTime − 5s}, so a
 * transaction that was in flight during the pull is re-served rather than skipped.
 *
 * <p>Proving it needs a controlled commit order:
 *
 * <pre>
 *   T1  begin, insert the late session (stamped t10), DO NOT COMMIT
 *   T2  begin, insert the early session (stamped t12), COMMIT
 *   pull at t14 → sees T2 only, and its cursor must sit at t14 − 5s, which is BEFORE t10
 *   T1  COMMIT
 *   pull from that cursor → the late session arrives
 * </pre>
 *
 * <h2>Why {@link StagedWindow}, and only half of it</h2>
 *
 * <p>{@link StagedWindow#open} is exactly the held side this needs: a transaction opened on a
 * thread of its own, its body run, and the transaction then held open until the test says otherwise
 * — with the fixture throwing rather than returning if the body never reaches the window, and a
 * hard timeout on every wait so a staging that goes wrong fails instead of hanging CI.
 *
 * <p>{@link StagedWindow#meet} is <b>not</b> used, and could not be: it returns only once {@code
 * pg_blocking_pids} reports the arrival blocked on a lock the holder holds. The arrival here is a
 * pull, and a pull is never blocked — under READ COMMITTED it simply does not see the uncommitted
 * row, which is the entire premise of this test. Staging it through {@code meet} would time out
 * after ten seconds and be reported in the words that fixture reserves for a race that silently
 * stopped racing. The pull therefore runs on the test's own thread, inside the window.
 *
 * <h2>Wiring</h2>
 *
 * <p><b>Not {@code @Transactional}</b>: the whole subject is real commits, and a test-owned
 * transaction would collapse the two into one. Nothing rolls back, so cleanup is explicit.
 *
 * <p><b>The clock is not frozen</b>, unlike most integration tests on this branch. The lag is
 * measured against real elapsed time; against a fixed clock {@code serverTime − LAG} is a constant
 * and the horizon would land in the same place whatever the rows did, which is a test that cannot
 * fail. The rows are stamped by PostgreSQL's own {@code now()} — the transaction's start time, so
 * the late row's stamp is taken when its transaction begins and its commit happens whenever this
 * test releases it, which is the inversion the spec describes.
 *
 * <p>Both pulls ask for the largest page they may. The second one is asserted to <em>contain</em>
 * the late session, never to exclude the early one: the whole test runs well inside the five-second
 * window, so the early row is re-served too. That is the lag working, not failing.
 */
class SyncLagIT extends AbstractIntegrationTest {

  @Autowired private PullAssembler pullAssembler;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate transactions;
  @Autowired private ObjectMapper objectMapper;

  private UUID user;

  @BeforeEach
  void emptyTheSystemAndAdmitAUser() {
    // One container serves the whole suite and several classes deliberately leave their rows in
    // it; a catalogue exercise is visible to every user, so without this the page below would
    // carry whatever earlier classes happened to write.
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    user = insertUser();
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_deliverTheLateCommit_when_itLandsBehindAPullsWatermark() {
    // given: a session written and its transaction held open, uncommitted
    UUID lateId = UuidV7.generate();
    UUID earlyId = UuidV7.generate();
    PullResponse first;
    try (StagedWindow<Void> lateCommit =
        StagedWindow.open(
            transactions,
            jdbc,
            "the late session",
            () -> {
              insertSession(lateId);
              return null;
            })) {

      // and: a second session written and committed while the first is still open — so the two
      // commit in the opposite order to the one they were stamped in
      insertSession(earlyId);

      // when: a pull runs inside the window, seeing only the committed row
      first = pullAssembler.pull(user, null, 200, false, EnumSet.allOf(SyncEntityType.class));

      // then: the late row is invisible to it, exactly as READ COMMITTED promises
      assertThat(idsIn(first)).contains(earlyId).doesNotContain(lateId);

      // and: the late transaction finally commits, behind the instant that pull observed
      lateCommit.release();
    }

    // then: the next pull still delivers it, because the cursor was rewound by the safety lag
    // rather than advanced to the newest row this page carried
    PullResponse second =
        pullAssembler.pull(
            user, first.nextCursor(), 200, false, EnumSet.allOf(SyncEntityType.class));
    assertThat(idsIn(second)).contains(lateId);
  }

  private List<UUID> idsIn(PullResponse response) {
    return response.changes().stream()
        .filter(change -> change.entityType() == SyncEntityType.WORKOUT_SESSION)
        .map(change -> objectMapper.convertValue(change.fields(), WorkoutSessionResponse.class))
        .map(WorkoutSessionResponse::id)
        .toList();
  }

  /**
   * {@code updated_at} is left to the column's own {@code DEFAULT now()}, which PostgreSQL resolves
   * to the transaction's start time — stamped as the row is written and not as it commits, the
   * property the whole test turns on.
   */
  private void insertSession(UUID id) {
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version) "
            + "VALUES (?, ?, ?, 'DRAFT', 0)",
        id,
        user,
        LocalDate.of(2026, 8, 21));
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail("sync-lag"),
        "$2a$12$notarealhash",
        "Sync Lag Probe");
    return id;
  }
}
