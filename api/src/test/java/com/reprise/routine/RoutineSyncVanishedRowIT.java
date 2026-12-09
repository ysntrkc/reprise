package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.sync.PullAssembler;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.dto.response.DeletionResponse;
import com.reprise.sync.dto.response.PullResponse;

import tools.jackson.databind.ObjectMapper;

/**
 * A routine that is live when the keyset query reads it and deleted by the time its payload is read
 * — the routine half of the race {@code SessionSyncVanishedRowIT} stages, and the record of why the
 * two aggregates do not behave the same way inside it.
 *
 * <p>{@code RoutineFeedReader} decides a row is live from the keyset query's own copy and then
 * resolves the payload through {@code RoutineService.get}. Those are two statements, PostgreSQL
 * runs READ COMMITTED, and {@code PullAssembler.pull} being {@code @Transactional(readOnly = true)}
 * does not make them one snapshot — each takes its own. On the session side that window ends in
 * {@code ResourceNotFoundException} escaping and failing the entire page.
 *
 * <p><b>Here it does not, and the reason is worth pinning rather than assuming.</b> {@code
 * RoutineDetailReader.require} resolves through {@code findById}, and the keyset query has already
 * put this very row in the persistence context that single transaction shares — so {@code findById}
 * answers from that context without going back to the database, sees the {@code deletedAt} the row
 * had when it was loaded, and serves a stale live copy. The children <em>are</em> re-read, so the
 * payload arrives with its exercise list emptied by the delete. Nothing fails and nothing is lost:
 * the delete bumped {@code updated_at} past the cursor this page returns, so the next pull replaces
 * that stale copy with the tombstone.
 *
 * <p>That is an accident of one repository call, not a property of the feed. The guard in {@code
 * SyncRecord.ofRow} sits on this path too, unreachable today and deliberately kept: change {@code
 * require} to the derived query its session counterpart uses, or take the transaction off {@code
 * pull}, and this handler throws exactly as that one did.
 *
 * <h2>Staging it</h2>
 *
 * <p>{@code StagedWindow} does not fit. It returns only once {@code pg_blocking_pids} reports the
 * arrival blocked on a lock the holder holds, and nothing here takes a conflicting lock — a {@code
 * SELECT} under READ COMMITTED simply sees whatever committed before it ran. The fixture would time
 * out and report the words it reserves for a race that silently stopped racing, exactly as {@code
 * SyncLagIT} records for the same reason.
 *
 * <p>So the window is opened at the one seam between the two statements: {@code
 * RoutineService.get}, spied so that its first call commits the delete before delegating.
 * Everything after that is production code against a real second connection and a real commit; the
 * seam decides only <em>when</em> the delete lands.
 *
 * <p><b>The fixtures are stamped in the past on purpose.</b> A row stamped {@code now()} is at or
 * past the lag horizon, so {@code PullAssembler} answers with {@code serverTime − LAG} and the next
 * pull re-serves the last five seconds whatever this page did — an assertion that cannot fail.
 * Stamping days back puts the cursor on the page's own last surviving row, which is the position
 * the convergence claim actually rests on.
 */
class RoutineSyncVanishedRowIT extends AbstractIntegrationTest {

  private static final Instant EARLIER = Instant.parse("2026-08-20T10:00:00Z");
  private static final Instant LATER = Instant.parse("2026-08-20T11:00:00Z");

  @Autowired private PullAssembler pullAssembler;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;
  @MockitoSpyBean private RoutineService routines;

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
  void should_serveThePageAndConverge_when_aRowIsDeletedBetweenTheTwoStatements() {
    // given: two live routines, the newer of which is the last row the page will carry
    UUID survivor = insertRoutine("Survivor", EARLIER);
    UUID victim = insertRoutine("Victim", LATER);
    deleteOnFirstPayloadRead(victim);

    // when: the pull resolves the victim's payload after another connection has deleted it
    PullResponse first =
        pullAssembler.pull(user, null, 200, false, EnumSet.allOf(SyncEntityType.class));

    // then: the page is served rather than failed — and the victim is still in it, resolved from
    // the persistence context the keyset query filled, which is the asymmetry this class records
    assertThat(routineIdsIn(first)).containsExactly(survivor, victim);
    assertThat(deletedIdsIn(first)).doesNotContain(victim);

    // and: the delete bumped updated_at past the cursor this page returned, so the next pull
    // re-selects the row and replaces that stale copy with the tombstone it has become
    PullResponse second =
        pullAssembler.pull(
            user, first.nextCursor(), 200, false, EnumSet.allOf(SyncEntityType.class));
    assertThat(deletedIdsIn(second)).contains(victim);
    assertThat(routineIdsIn(second)).doesNotContain(victim);
  }

  /**
   * Spies {@code RoutineService.get} so that its first call — which happens after the keyset query
   * has already returned the row as live — commits the delete on another connection and only then
   * delegates. One call, not every call: the second pull below must run undisturbed.
   */
  private void deleteOnFirstPayloadRead(UUID victim) {
    AtomicBoolean fired = new AtomicBoolean();
    doAnswer(
            invocation -> {
              if (fired.compareAndSet(false, true)) {
                softDeleteOnAnotherConnection(victim);
              }
              return invocation.callRealMethod();
            })
        .when(routines)
        .get(any(), any());
  }

  /**
   * The soft delete {@code RoutineService.delete} performs, run on a thread of its own so that it
   * takes a connection of its own and commits on it. Raw SQL rather than that method because it is
   * package-private to the write path and would need transaction plumbing of its own here; what the
   * pull can observe is the three columns it leaves behind.
   */
  private void softDeleteOnAnotherConnection(UUID id) {
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      pool.submit(
              () ->
                  jdbc.update(
                      "UPDATE routines SET deleted_at = now(), updated_at = now(),"
                          + " version = version + 1 WHERE id = ?",
                      id))
          .get(20, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } catch (ExecutionException | TimeoutException e) {
      throw new IllegalStateException("the concurrent delete never committed", e);
    } finally {
      pool.shutdownNow();
    }
  }

  private List<UUID> routineIdsIn(PullResponse response) {
    return response.changes().stream()
        .filter(change -> change.entityType() == SyncEntityType.ROUTINE)
        .map(change -> objectMapper.convertValue(change.fields(), RoutineDetailResponse.class))
        .map(RoutineDetailResponse::id)
        .toList();
  }

  private List<UUID> deletedIdsIn(PullResponse response) {
    return response.deletions().stream().map(DeletionResponse::entityId).toList();
  }

  private UUID insertRoutine(String name, Instant updatedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, version, updated_at) VALUES (?, ?, ?, 0, ?)",
        id,
        user,
        name,
        Timestamp.from(updatedAt));
    return id;
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail("routine-vanished-row"),
        "$2a$12$notarealhash",
        "Vanished Row Probe");
    return id;
  }
}
