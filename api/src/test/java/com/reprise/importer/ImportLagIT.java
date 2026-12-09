package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.reprise.AbstractIntegrationTest;
import com.reprise.fixture.ExportRowBuilder;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.importer.dto.request.NameAction;
import com.reprise.importer.dto.request.NameDecision;
import com.reprise.session.SessionImportWriter;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.sync.PullAssembler;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.dto.response.PullResponse;

/**
 * The only bulk writer against {@link PullAssembler}'s five-second lag: a confirm is one
 * transaction, its rows are stamped as they are written and visible only at commit, so one that
 * runs longer than the lag lets a pull move the cursor past rows nobody can see yet.
 *
 * <p>The confirm runs on its own thread and is paused inside the write of its second session, after
 * the first session and the custom exercise are stamped. The real clock is the one that matters
 * (the lag is measured against it), so the pause is a real wait a little over the lag. Not
 * {@code @Transactional}: the claim is about real commits. A second user's session is the owner
 * scoping witness.
 */
class ImportLagIT extends AbstractIntegrationTest {

  @Autowired private ImportService importService;
  @Autowired private PullAssembler pullAssembler;
  @Autowired private JdbcTemplate jdbc;
  @MockitoSpyBean private SessionImportWriter writer;

  private UUID mine;
  private UUID theirs;

  @BeforeEach
  void twoRealUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    mine = fixture.user().id();
    theirs = fixture.user().id();
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_deliverEveryImportedRow_when_aConfirmOutlastsThePullLag() throws Exception {
    // given: another user's session stamped later than anything the confirm writes, so a restamp
    // that forgot its owner would match it on time alone
    UUID theirSession = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version, updated_at) "
            + "VALUES (?, ?, ?, 'DRAFT', 4, '2099-01-01T00:00:00Z')",
        theirSession,
        theirs,
        LocalDate.of(2026, 8, 20));
    UUID firstId = UUID.randomUUID();
    UUID secondId = UUID.randomUUID();
    ImportConfirmRequest request =
        new ImportConfirmRequest(
            List.of(row(firstId, "Lag Press", 1), row(secondId, "Lag Press", 2)),
            List.of(new NameDecision("Lag Press", NameAction.CREATE, null)));
    CountDownLatch firstWritten = new CountDownLatch(1);
    CountDownLatch carryOn = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    Mockito.doAnswer(
            invocation -> {
              if (calls.incrementAndGet() == 2) {
                firstWritten.countDown();
                assertThat(carryOn.await(30, TimeUnit.SECONDS)).isTrue();
              }
              return invocation.callRealMethod();
            })
        .when(writer)
        .upsert(Mockito.any(UUID.class), Mockito.any(CreateSessionRequest.class));

    // when: the confirm is mid-write, longer than the lag after its first rows were stamped,
    // and a pull runs in that window
    CompletableFuture<?> confirm =
        CompletableFuture.runAsync(() -> importService.confirm(mine, request));
    assertThat(firstWritten.await(30, TimeUnit.SECONDS)).isTrue();
    Thread.sleep(5_500); // PullAssembler.LAG is 5 s
    PullResponse during = pull(null);
    carryOn.countDown();
    confirm.get(30, TimeUnit.SECONDS);

    // then: a pull from that cursor still carries every imported row
    PullResponse after = pull(during.nextCursor());
    assertThat(ids(after, SyncEntityType.WORKOUT_SESSION)).contains(firstId, secondId);
    assertThat(ids(after, SyncEntityType.EXERCISE)).hasSize(1);
    assertThat(restampedVersions(mine)).containsOnly(0);
    // and: the other user's row is untouched, stamp and version
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, theirSession))
        .isEqualTo(4);
    assertThat(
            jdbc.queryForObject(
                "SELECT updated_at = '2099-01-01T00:00:00Z' FROM workout_sessions WHERE id = ?",
                Boolean.class,
                theirSession))
        .isTrue();
  }

  private List<Integer> restampedVersions(UUID user) {
    return jdbc.queryForList(
        "SELECT version FROM workout_sessions WHERE user_id = ?", Integer.class, user);
  }

  private PullResponse pull(String cursor) {
    return pullAssembler.pull(mine, cursor, 200, false, EnumSet.allOf(SyncEntityType.class));
  }

  private static List<UUID> ids(PullResponse response, SyncEntityType type) {
    return response.changes().stream()
        .filter(change -> change.entityType() == type)
        .map(change -> UUID.fromString(change.fields().get("id").toString()))
        .toList();
  }

  private static SessionExportRow row(UUID sessionId, String exerciseName, int day) {
    return ExportRowBuilder.row()
        .sessionId(sessionId)
        .performedOn(LocalDate.of(2026, 9, day))
        .exerciseName(exerciseName)
        .orderIndex((short) 0)
        .setIndex((short) 0)
        .reps((short) 5)
        .build();
  }
}
