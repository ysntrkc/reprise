package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.VersionConflictException;
import com.reprise.sync.ConflictReason;

@Transactional
class SymptomServiceRefusalIT extends AbstractIntegrationTest {

  private static final LocalDate DAY = LocalDate.of(2020, 4, 5);
  private static final Instant CLIENT_AT = Instant.parse("2020-04-05T12:00:00Z");
  private static final Timestamp DELETED_AT = Timestamp.from(Instant.parse("2020-04-06T00:00:00Z"));

  @Autowired private SymptomService service;
  @Autowired private SymptomEntryRepository entries;
  @Autowired private SymptomIssueRepository issues;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;

  @Test
  void should_refuseUpdateAndDeleteWithDeletedReasonAndVersion_when_entryIsSoftDeleted() {
    // Given
    UUID caller = fixture.user().id();
    UUID entryId = UuidV7.generate();
    SymptomEntry created = service.createEntry(caller, defaultEntry(entryId), CLIENT_AT, null);
    jdbc.update("UPDATE symptom_entries SET deleted_at = ? WHERE id = ?", DELETED_AT, entryId);
    entityManager.clear();
    int version = created.getVersion();

    // When/Then: update is refused with DELETED reason and server version
    assertDeleted(
        version,
        () ->
            service.updateEntry(
                caller,
                entryId,
                version,
                entry(entryId, "SHOULDER_RIGHT", (short) 5, "Mutated description"),
                CLIENT_AT,
                null));

    // When/Then: delete is refused with DELETED reason and server version
    assertDeleted(version, () -> service.deleteEntry(caller, entryId, version, CLIENT_AT, null));

    // Then: nothing was written to the database
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at FROM symptom_entries WHERE id = ?", Timestamp.class, entryId))
        .isEqualTo(DELETED_AT);
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM symptom_entries WHERE id = ?", Integer.class, entryId))
        .isEqualTo(version);
    assertThat(
            jdbc.queryForObject(
                "SELECT body_region FROM symptom_entries WHERE id = ?", String.class, entryId))
        .isEqualTo("KNEE_LEFT");
    assertThat(
            jdbc.queryForObject(
                "SELECT severity FROM symptom_entries WHERE id = ?", Short.class, entryId))
        .isEqualTo((short) 4);

    SymptomEntry loaded = entries.findByIdAndUserId(entryId, caller).orElseThrow();
    assertThat(loaded.getDeletedAt()).isEqualTo(DELETED_AT.toInstant());
    assertThat(loaded.getVersion()).isEqualTo(version);
    assertThat(loaded.getBodyRegion()).isEqualTo("KNEE_LEFT");
    assertThat(loaded.getSeverity()).isEqualTo((short) 4);
  }

  @Test
  void should_refuseUpdateAndDeleteWithDeletedReasonAndVersion_when_issueIsSoftDeleted() {
    // Given
    UUID caller = fixture.user().id();
    UUID issueId = UuidV7.generate();
    SymptomIssue created =
        service.createIssue(caller, issue(issueId, "Original title"), CLIENT_AT, null);
    jdbc.update("UPDATE symptom_issues SET deleted_at = ? WHERE id = ?", DELETED_AT, issueId);
    entityManager.clear();
    int version = created.getVersion();

    // When/Then: update is refused with DELETED reason and server version
    assertDeleted(
        version,
        () ->
            service.updateIssue(
                caller, issueId, version, issue(issueId, "Mutated title"), CLIENT_AT, null));

    // When/Then: delete is refused with DELETED reason and server version
    assertDeleted(version, () -> service.deleteIssue(caller, issueId, version, CLIENT_AT, null));

    // Then: nothing was written to the database
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at FROM symptom_issues WHERE id = ?", Timestamp.class, issueId))
        .isEqualTo(DELETED_AT);
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM symptom_issues WHERE id = ?", Integer.class, issueId))
        .isEqualTo(version);

    SymptomIssue loaded = issues.findByIdAndUserId(issueId, caller).orElseThrow();
    assertThat(loaded.getDeletedAt()).isEqualTo(DELETED_AT.toInstant());
    assertThat(loaded.getVersion()).isEqualTo(version);
    assertThat(loaded.getTitle()).isEqualTo("Original title");
  }

  @Test
  void
      should_throwVersionConflictExceptionAndLeaveRowUnchanged_when_updatingOrDeletingEntryWithStaleIfMatch() {
    // Given
    UUID caller = fixture.user().id();
    UUID entryId = UuidV7.generate();
    SymptomEntry created = service.createEntry(caller, defaultEntry(entryId), CLIENT_AT, null);
    int currentVersion = created.getVersion();
    int staleVersion = currentVersion + 1;

    // When/Then: update with stale version throws VersionConflictException
    assertVersionConflict(
        currentVersion,
        () ->
            service.updateEntry(
                caller,
                entryId,
                staleVersion,
                entry(entryId, "SHOULDER_RIGHT", (short) 5, "Mutated description"),
                CLIENT_AT,
                null));

    // When/Then: delete with stale version throws VersionConflictException
    assertVersionConflict(
        currentVersion, () -> service.deleteEntry(caller, entryId, staleVersion, CLIENT_AT, null));

    // Then: row remains active and unchanged in the database
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at FROM symptom_entries WHERE id = ?", Timestamp.class, entryId))
        .isNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM symptom_entries WHERE id = ?", Integer.class, entryId))
        .isEqualTo(currentVersion);
    assertThat(
            jdbc.queryForObject(
                "SELECT body_region FROM symptom_entries WHERE id = ?", String.class, entryId))
        .isEqualTo("KNEE_LEFT");
    assertThat(
            jdbc.queryForObject(
                "SELECT severity FROM symptom_entries WHERE id = ?", Short.class, entryId))
        .isEqualTo((short) 4);

    SymptomEntry loaded = entries.findByIdAndUserId(entryId, caller).orElseThrow();
    assertThat(loaded.getDeletedAt()).isNull();
    assertThat(loaded.getVersion()).isEqualTo(currentVersion);
    assertThat(loaded.getBodyRegion()).isEqualTo("KNEE_LEFT");
    assertThat(loaded.getSeverity()).isEqualTo((short) 4);
  }

  @Test
  void
      should_throwVersionConflictExceptionAndLeaveRowUnchanged_when_updatingOrDeletingIssueWithStaleIfMatch() {
    // Given
    UUID caller = fixture.user().id();
    UUID issueId = UuidV7.generate();
    SymptomIssue created =
        service.createIssue(caller, issue(issueId, "Original title"), CLIENT_AT, null);
    int currentVersion = created.getVersion();
    int staleVersion = currentVersion + 1;

    // When/Then: update with stale version throws VersionConflictException
    assertVersionConflict(
        currentVersion,
        () ->
            service.updateIssue(
                caller, issueId, staleVersion, issue(issueId, "Mutated title"), CLIENT_AT, null));

    // When/Then: delete with stale version throws VersionConflictException
    assertVersionConflict(
        currentVersion, () -> service.deleteIssue(caller, issueId, staleVersion, CLIENT_AT, null));

    // Then: row remains active and unchanged in the database
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at FROM symptom_issues WHERE id = ?", Timestamp.class, issueId))
        .isNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM symptom_issues WHERE id = ?", Integer.class, issueId))
        .isEqualTo(currentVersion);

    SymptomIssue loaded = issues.findByIdAndUserId(issueId, caller).orElseThrow();
    assertThat(loaded.getDeletedAt()).isNull();
    assertThat(loaded.getVersion()).isEqualTo(currentVersion);
    assertThat(loaded.getTitle()).isEqualTo("Original title");
  }

  private static void assertDeleted(
      int expectedVersion, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
    assertThatThrownBy(operation)
        .isInstanceOfSatisfying(
            SymptomWriteRefusalException.class,
            refusal -> {
              assertThat(refusal.reason()).isEqualTo(ConflictReason.DELETED);
              assertThat(refusal.serverVersion()).isEqualTo(expectedVersion);
            });
  }

  private static void assertVersionConflict(
      int expectedServerVersion, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
    assertThatThrownBy(operation)
        .isInstanceOfSatisfying(
            VersionConflictException.class,
            conflict -> assertThat(conflict.serverVersion()).isEqualTo(expectedServerVersion));
  }

  private static SymptomEntryPayload defaultEntry(UUID id) {
    return entry(id, "KNEE_LEFT", (short) 4, "After training");
  }

  private static SymptomEntryPayload entry(
      UUID id, String bodyRegion, short severity, String description) {
    return new SymptomEntryPayload(
        id, DAY, bodyRegion, severity, description, null, null, null, null, null, null, null, null);
  }

  private static SymptomIssuePayload issue(UUID id, String title) {
    return new SymptomIssuePayload(id, title, null, DAY, null, null, null, null, null);
  }
}
