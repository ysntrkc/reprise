package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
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
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.sync.PullAssembler;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.dto.response.DeletionResponse;
import com.reprise.sync.dto.response.PullResponse;

import tools.jackson.databind.ObjectMapper;

/**
 * The session aggregate's half of the concurrent-delete race — {@code RoutineSyncVanishedRowIT}
 * carries the reasoning, the reason {@code StagedWindow} cannot stage this shape of race, and why
 * the fixtures are stamped in the past rather than at {@code now()}.
 *
 * <p>The two handlers must agree here or a client sees one aggregate fail a page and the other drop
 * a row from it, so the behaviour is pinned on both rather than on whichever one was written first.
 */
class SessionSyncVanishedRowIT extends AbstractIntegrationTest {

  private static final Instant EARLIER = Instant.parse("2026-08-20T10:00:00Z");
  private static final Instant LATER = Instant.parse("2026-08-20T11:00:00Z");

  @Autowired private PullAssembler pullAssembler;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;
  @MockitoSpyBean private WorkoutSessionService sessions;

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
  void should_dropTheVanishedRowAndServeTheRest_when_itIsDeletedBetweenTheTwoStatements() {
    // given: two live sessions, the newer of which is the last row the page will carry
    UUID survivor = insertSession(EARLIER);
    UUID victim = insertSession(LATER);
    deleteOnFirstPayloadRead(victim);

    // when: the pull resolves the victim's payload after another connection has deleted it
    PullResponse first =
        pullAssembler.pull(user, null, 200, false, EnumSet.allOf(SyncEntityType.class));

    // then: the page is served, minus the row that no longer exists — not failed
    assertThat(sessionIdsIn(first)).containsExactly(survivor);
    assertThat(deletedIdsIn(first)).doesNotContain(victim);

    // and: the delete bumped updated_at past the cursor this page returned, so the next pull
    // re-selects the row and delivers it as the tombstone it now is
    PullResponse second =
        pullAssembler.pull(
            user, first.nextCursor(), 200, false, EnumSet.allOf(SyncEntityType.class));
    assertThat(deletedIdsIn(second)).contains(victim);
  }

  @Test
  void should_answerWithTheLagHorizon_when_theVanishedRowWasTheWholePage() {
    // given: one live session and nothing else — dropping it empties the page, so the cursor
    // cannot come from a surviving row and falls back to serverTime − LAG
    UUID victim = insertSession(EARLIER);
    deleteOnFirstPayloadRead(victim);

    // when
    PullResponse first =
        pullAssembler.pull(user, null, 200, false, EnumSet.allOf(SyncEntityType.class));

    // then: an empty page rather than a failed one, and a cursor that is still usable
    assertThat(sessionIdsIn(first)).isEmpty();
    assertThat(first.nextCursor()).isNotNull();
    assertThat(first.hasMore()).isFalse();

    // and: the horizon sits before the instant the delete stamped, so the tombstone still arrives
    PullResponse second =
        pullAssembler.pull(
            user, first.nextCursor(), 200, false, EnumSet.allOf(SyncEntityType.class));
    assertThat(deletedIdsIn(second)).contains(victim);
  }

  /** See {@code RoutineSyncVanishedRowIT} for why one call and not every call. */
  private void deleteOnFirstPayloadRead(UUID victim) {
    AtomicBoolean fired = new AtomicBoolean();
    doAnswer(
            invocation -> {
              if (fired.compareAndSet(false, true)) {
                softDeleteOnAnotherConnection(victim);
              }
              return invocation.callRealMethod();
            })
        .when(sessions)
        .get(any(), any());
  }

  private void softDeleteOnAnotherConnection(UUID id) {
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      pool.submit(
              () ->
                  jdbc.update(
                      "UPDATE workout_sessions SET deleted_at = now(), updated_at = now(),"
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

  private List<UUID> sessionIdsIn(PullResponse response) {
    return response.changes().stream()
        .filter(change -> change.entityType() == SyncEntityType.WORKOUT_SESSION)
        .map(change -> objectMapper.convertValue(change.fields(), WorkoutSessionResponse.class))
        .map(WorkoutSessionResponse::id)
        .toList();
  }

  private List<UUID> deletedIdsIn(PullResponse response) {
    return response.deletions().stream().map(DeletionResponse::entityId).toList();
  }

  private UUID insertSession(Instant updatedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version, updated_at)"
            + " VALUES (?, ?, ?, 'DRAFT', 0, ?)",
        id,
        user,
        LocalDate.of(2026, 8, 21),
        Timestamp.from(updatedAt));
    return id;
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail("session-vanished-row"),
        "$2a$12$notarealhash",
        "Vanished Row Probe");
    return id;
  }
}
