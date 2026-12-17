package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.symptom.SymptomEntryPayload;
import com.reprise.symptom.SymptomIssuePayload;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.PullResponse;
import com.reprise.sync.dto.response.PushResponse;

import tools.jackson.databind.ObjectMapper;

class SymptomSyncRoundTripIT extends AbstractIntegrationTest {

  private static final Instant CLIENT_TIME = Instant.parse("2026-09-20T09:00:00Z");
  private static final Set<SyncEntityType> SYMPTOMS =
      Set.of(SyncEntityType.SYMPTOM_ENTRY, SyncEntityType.SYMPTOM_ISSUE);

  @Autowired private SyncService sync;
  @Autowired private PullAssembler pulls;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper mapper;

  private UUID userA;
  private UUID userB;

  @BeforeEach
  void createTwoUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userA = fixture.user().id();
    userB = fixture.user().id();
  }

  @AfterEach
  void clearRows() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_reportTheStampVersion_when_aLostSymptomIssueUpdateIsReplayed() {
    // Given: the server committed a rename stamped after the original create.
    UUID issue = UuidV7.generate();
    SyncEntityType type = SyncEntityType.SYMPTOM_ISSUE;
    assertThat(
            push(userA, mutation(type, SyncOperation.UPSERT, issue, null, issueBody("Knee rehab")))
                .applied())
        .containsExactly(issue);
    int base = version("symptom_issues", issue);
    Instant renameStamp = CLIENT_TIME.plusSeconds(60);
    MutationRequest update =
        new MutationRequest(
            type,
            SyncOperation.UPSERT,
            issue,
            base,
            renameStamp,
            mapper.valueToTree(issueBody("Knee recovery")),
            null);
    assertThat(push(userA, update).applied()).containsExactly(issue);

    // When
    PushResponse replay = push(userA, update);

    // Then
    assertThat(replay.conflicts())
        .singleElement()
        .satisfies(
            conflict -> {
              assertThat(conflict.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              assertThat(conflict.serverVersion()).isGreaterThan(base);
              assertThat(stampOf(conflict.serverPayload())).isEqualTo(renameStamp.toString());
              assertThat(mapper.valueToTree(conflict).path("stampVersion").intValue())
                  .isEqualTo(conflict.serverVersion());
            });
  }

  @Test
  void should_roundTripBothTypes_when_createdUpdatedAndDeletedThroughSync() {
    // Given: the issue precedes the entry that links to it.
    UUID issue = UuidV7.generate();
    UUID entry = UuidV7.generate();
    PushResponse created =
        push(
            userA,
            mutation(
                SyncEntityType.SYMPTOM_ISSUE,
                SyncOperation.UPSERT,
                issue,
                null,
                issueBody("Knee rehab")),
            mutation(
                SyncEntityType.SYMPTOM_ENTRY,
                SyncOperation.UPSERT,
                entry,
                null,
                entryBody(issue, 4)));

    // When/Then: create persists and both live records reach pull.
    assertThat(created.applied()).containsExactly(issue, entry);
    assertThat(created.conflicts()).isEmpty();
    assertThat(readDate("symptom_issues", "opened_on", issue))
        .isEqualTo(LocalDate.parse("2026-09-20"));
    assertThat(readDate("symptom_entries", "occurred_on", entry))
        .isEqualTo(LocalDate.parse("2026-09-20"));

    PullResponse first = pulls.pull(userA, null, 50, false, SYMPTOMS);
    assertThat(first.changes()).hasSize(2);
    assertThat(first.changes())
        .anySatisfy(
            change -> {
              assertThat(change.entityType()).isEqualTo(SyncEntityType.SYMPTOM_ISSUE);
              assertThat(change.fields().get("title")).isEqualTo("Knee rehab");
            })
        .anySatisfy(
            change -> {
              assertThat(change.entityType()).isEqualTo(SyncEntityType.SYMPTOM_ENTRY);
              assertThat(change.fields().get("issueId").toString()).isEqualTo(issue.toString());
            });

    // Given/When: a stale edit produces both copies, checking actual fields on the server copy.
    PushResponse stale =
        push(
            userA,
            mutation(
                SyncEntityType.SYMPTOM_ISSUE,
                SyncOperation.UPSERT,
                issue,
                99,
                issueBody("Knee conflict")),
            mutation(
                SyncEntityType.SYMPTOM_ENTRY,
                SyncOperation.UPSERT,
                entry,
                99,
                entryBody(issue, 8)));
    assertThat(stale.applied()).isEmpty();
    assertThat(stale.conflicts())
        .hasSize(2)
        .anySatisfy(
            conflict -> {
              assertThat(conflict.entityType()).isEqualTo(SyncEntityType.SYMPTOM_ISSUE);
              assertThat(conflict.entityId()).isEqualTo(issue);
              assertThat(conflict.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              assertThat(conflict.serverVersion()).isEqualTo(version("symptom_issues", issue));
              assertThat(conflict.serverPayload()).isInstanceOf(SymptomIssuePayload.class);
              SymptomIssuePayload payload = (SymptomIssuePayload) conflict.serverPayload();
              assertThat(payload.id()).isEqualTo(issue);
              assertThat(payload.title()).isEqualTo("Knee rehab");
              assertThat(payload.openedOn()).isEqualTo(LocalDate.parse("2026-09-20"));
              assertThat(payload.resolvedOn()).isNull();
              assertThat(payload.version()).isEqualTo(version("symptom_issues", issue));
              assertThat(payload.deletedAt()).isNull();
              assertThat(stampOf(payload)).isEqualTo(CLIENT_TIME.toString());
            })
        .anySatisfy(
            conflict -> {
              assertThat(conflict.entityType()).isEqualTo(SyncEntityType.SYMPTOM_ENTRY);
              assertThat(conflict.entityId()).isEqualTo(entry);
              assertThat(conflict.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
              assertThat(conflict.serverVersion()).isEqualTo(version("symptom_entries", entry));
              assertThat(conflict.serverPayload()).isInstanceOf(SymptomEntryPayload.class);
              SymptomEntryPayload payload = (SymptomEntryPayload) conflict.serverPayload();
              assertThat(payload.id()).isEqualTo(entry);
              assertThat(payload.occurredOn()).isEqualTo(LocalDate.parse("2026-09-20"));
              assertThat(payload.bodyRegion()).isEqualTo("KNEE_LEFT");
              assertThat(payload.severity()).isEqualTo((short) 4);
              assertThat(payload.issueId()).isEqualTo(issue);
              assertThat(payload.version()).isEqualTo(version("symptom_entries", entry));
              assertThat(payload.deletedAt()).isNull();
              assertThat(stampOf(payload)).isEqualTo(CLIENT_TIME.toString());
            });

    // When/Then: current versions update both records.
    PushResponse updated =
        push(
            userA,
            mutation(
                SyncEntityType.SYMPTOM_ISSUE,
                SyncOperation.UPSERT,
                issue,
                version("symptom_issues", issue),
                issueBody("Knee follow-up")),
            mutation(
                SyncEntityType.SYMPTOM_ENTRY,
                SyncOperation.UPSERT,
                entry,
                version("symptom_entries", entry),
                entryBody(issue, 2)));
    assertThat(updated.applied()).containsExactly(issue, entry);
    PullResponse second = pulls.pull(userA, null, 50, true, SYMPTOMS);
    assertThat(second.changes())
        .anySatisfy(
            change -> {
              assertThat(change.entityType()).isEqualTo(SyncEntityType.SYMPTOM_ISSUE);
              assertThat(change.fields().get("title")).isEqualTo("Knee follow-up");
            })
        .anySatisfy(
            change -> {
              assertThat(change.entityType()).isEqualTo(SyncEntityType.SYMPTOM_ENTRY);
              assertThat(change.fields().get("severity")).isEqualTo((short) 2);
            });

    // When/Then: deletion yields tombstones for both roots.
    PushResponse deleted =
        push(
            userA,
            mutation(
                SyncEntityType.SYMPTOM_ENTRY,
                SyncOperation.DELETE,
                entry,
                version("symptom_entries", entry),
                null),
            mutation(
                SyncEntityType.SYMPTOM_ISSUE,
                SyncOperation.DELETE,
                issue,
                version("symptom_issues", issue),
                null));
    assertThat(deleted.applied()).containsExactly(entry, issue);
    PullResponse last = pulls.pull(userA, null, 50, true, SYMPTOMS);
    assertThat(last.changes()).isEmpty();
    assertThat(last.deletions())
        .extracting(deletion -> deletion.entityId())
        .containsExactlyInAnyOrder(entry, issue);
  }

  @Test
  void should_hideForeignRowsAndRefuseForeignWrites_when_twoUsersSync() {
    // Given: B's rows exist first and are older than A's rows.
    UUID issueB = UuidV7.generate();
    UUID entryB = UuidV7.generate();
    UUID issueA = UuidV7.generate();
    UUID entryA = UuidV7.generate();
    assertThat(
            push(
                    userB,
                    mutation(
                        SyncEntityType.SYMPTOM_ISSUE,
                        SyncOperation.UPSERT,
                        issueB,
                        null,
                        issueBody("B private")),
                    mutation(
                        SyncEntityType.SYMPTOM_ENTRY,
                        SyncOperation.UPSERT,
                        entryB,
                        null,
                        entryBody(issueB, 7)))
                .applied())
        .containsExactly(issueB, entryB);
    assertThat(
            push(
                    userA,
                    mutation(
                        SyncEntityType.SYMPTOM_ISSUE,
                        SyncOperation.UPSERT,
                        issueA,
                        null,
                        issueBody("A private")),
                    mutation(
                        SyncEntityType.SYMPTOM_ENTRY,
                        SyncOperation.UPSERT,
                        entryA,
                        null,
                        entryBody(issueA, 3)))
                .applied())
        .containsExactly(issueA, entryA);
    // PullAssembler asks each handler for limit + 1 rows, so B needs two rows ahead of A's before
    // an
    // unscoped id query would fill a one-row page with foreign ids and hide A's row entirely.
    UUID olderIssueB = UuidV7.generate();
    UUID olderEntryB = UuidV7.generate();
    assertThat(
            push(
                    userB,
                    mutation(
                        SyncEntityType.SYMPTOM_ISSUE,
                        SyncOperation.UPSERT,
                        olderIssueB,
                        null,
                        issueBody("B older")),
                    mutation(
                        SyncEntityType.SYMPTOM_ENTRY,
                        SyncOperation.UPSERT,
                        olderEntryB,
                        null,
                        entryBody(issueB, 5)))
                .applied())
        .containsExactly(olderIssueB, olderEntryB);
    stamp("symptom_issues", olderIssueB, CLIENT_TIME.minusSeconds(3));
    stamp("symptom_entries", olderEntryB, CLIENT_TIME.minusSeconds(3));
    stamp("symptom_issues", issueB, CLIENT_TIME.minusSeconds(2));
    stamp("symptom_issues", issueA, CLIENT_TIME.minusSeconds(1));
    stamp("symptom_entries", entryB, CLIENT_TIME.minusSeconds(2));
    stamp("symptom_entries", entryA, CLIENT_TIME.minusSeconds(1));

    // When/Then: each one-row feed page serves A, never B.
    PullResponse issues = pulls.pull(userA, null, 1, false, Set.of(SyncEntityType.SYMPTOM_ISSUE));
    PullResponse entries = pulls.pull(userA, null, 1, false, Set.of(SyncEntityType.SYMPTOM_ENTRY));
    assertThat(issues.changes())
        .singleElement()
        .satisfies(
            change ->
                assertThat(change.fields().get("id").toString()).isEqualTo(issueA.toString()));
    assertThat(entries.changes())
        .singleElement()
        .satisfies(
            change ->
                assertThat(change.fields().get("id").toString()).isEqualTo(entryA.toString()));
    assertThat(issues.changes().toString())
        .doesNotContain(issueB.toString(), olderIssueB.toString(), "B private", "B older");
    assertThat(entries.changes().toString())
        .doesNotContain(entryB.toString(), olderEntryB.toString());

    // When/Then: A cannot update or delete either of B's roots.
    for (SyncEntityType type :
        List.of(SyncEntityType.SYMPTOM_ENTRY, SyncEntityType.SYMPTOM_ISSUE)) {
      UUID foreign = type == SyncEntityType.SYMPTOM_ENTRY ? entryB : issueB;
      int before = version(table(type), foreign);
      Object body =
          type == SyncEntityType.SYMPTOM_ENTRY
              ? entryBody(issueB, 1)
              : issueBody("A tried to edit B");
      PushResponse update =
          push(userA, mutation(type, SyncOperation.UPSERT, foreign, before, body));
      PushResponse remove =
          push(userA, mutation(type, SyncOperation.DELETE, foreign, before, null));
      assertThat(update.conflicts())
          .singleElement()
          .satisfies(
              conflict -> {
                assertThat(conflict.reason()).isEqualTo(ConflictReason.FORBIDDEN);
                assertThat(conflict.serverPayload()).isNull();
              });
      assertThat(remove.conflicts())
          .singleElement()
          .satisfies(
              conflict -> {
                assertThat(conflict.reason()).isEqualTo(ConflictReason.FORBIDDEN);
                assertThat(conflict.serverPayload()).isNull();
              });
      assertThat(version(table(type), foreign)).isEqualTo(before);
      assertThat(
              jdbc.queryForObject(
                  "SELECT deleted_at IS NULL FROM " + table(type) + " WHERE id = ?",
                  Boolean.class,
                  foreign))
          .isTrue();
    }
  }

  /**
   * The stamp of the write a server copy holds, as it travels: what a device matches its own on.
   */
  private String stampOf(Object serverPayload) {
    return mapper.valueToTree(serverPayload).path("clientUpdatedAt").asString();
  }

  private PushResponse push(UUID user, MutationRequest... mutations) {
    return sync.push(user, new PushRequest(UuidV7.generate(), List.of(mutations)));
  }

  private MutationRequest mutation(
      SyncEntityType type, SyncOperation operation, UUID id, Integer baseVersion, Object payload) {
    return new MutationRequest(
        type,
        operation,
        id,
        baseVersion,
        CLIENT_TIME,
        payload == null ? null : mapper.valueToTree(payload),
        null);
  }

  private static Map<String, Object> issueBody(String title) {
    return Map.of("title", title, "openedOn", "2026-09-20");
  }

  private static Map<String, Object> entryBody(UUID issue, int severity) {
    return Map.of(
        "occurredOn",
        "2026-09-20",
        "bodyRegion",
        "KNEE_LEFT",
        "severity",
        severity,
        "issueId",
        issue.toString());
  }

  private int version(String table, UUID id) {
    return jdbc.queryForObject("SELECT version FROM " + table + " WHERE id = ?", Integer.class, id);
  }

  private LocalDate readDate(String table, String column, UUID id) {
    return jdbc.queryForObject(
        "SELECT " + column + " FROM " + table + " WHERE id = ?",
        (rs, rowNum) -> rs.getObject(column, LocalDate.class),
        id);
  }

  private void stamp(String table, UUID id, Instant instant) {
    jdbc.update(
        "UPDATE " + table + " SET updated_at = ? WHERE id = ?", Timestamp.from(instant), id);
  }

  private static String table(SyncEntityType type) {
    return type == SyncEntityType.SYMPTOM_ENTRY ? "symptom_entries" : "symptom_issues";
  }
}
