package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.sync.ConflictReason;

@Transactional
class SymptomServiceIT extends AbstractIntegrationTest {

  private static final LocalDate DAY = LocalDate.of(2020, 4, 5);
  private static final Instant CLIENT_AT = Instant.parse("2020-04-05T12:00:00Z");
  private static final Timestamp DELETED_AT = Timestamp.from(Instant.parse("2020-04-06T00:00:00Z"));

  @Autowired private SymptomService service;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;

  @Test
  void should_refuseAnotherUsersSessionWithoutWriting_when_creatingAnEntry() {
    // Given
    UUID caller = fixture.user().id();
    UUID other = fixture.user().id();
    UUID foreign = fixture.session(other, DAY).id();
    UUID entryId = UuidV7.generate();

    // When/Then
    assertThatThrownBy(
            () -> service.createEntry(caller, entry(entryId, foreign, null, null), CLIENT_AT, null))
        .isInstanceOf(UnresolvedSymptomReferenceException.class);
    assertNoEntry(entryId);
  }

  @Test
  void should_refuseAnotherUsersCustomExerciseWithoutWriting_when_creatingAnEntry() {
    // Given
    UUID caller = fixture.user().id();
    UUID other = fixture.user().id();
    UUID foreign = exercise(other, "Other user's lift");
    UUID entryId = UuidV7.generate();

    // When/Then
    assertThatThrownBy(
            () -> service.createEntry(caller, entry(entryId, null, foreign, null), CLIENT_AT, null))
        .isInstanceOf(UnresolvedSymptomReferenceException.class);
    assertNoEntry(entryId);
  }

  @Test
  void should_refuseAnotherUsersIssueWithoutWriting_when_creatingAnEntry() {
    // Given
    UUID caller = fixture.user().id();
    UUID other = fixture.user().id();
    UUID foreign =
        service
            .createIssue(other, issue(UuidV7.generate(), "Other issue"), CLIENT_AT, null)
            .getId();
    UUID entryId = UuidV7.generate();

    // When/Then
    assertThatThrownBy(
            () -> service.createEntry(caller, entry(entryId, null, null, foreign), CLIENT_AT, null))
        .isInstanceOf(UnresolvedSymptomReferenceException.class);
    assertNoEntry(entryId);
  }

  @Test
  void should_acceptAllThreeOwnTombstonedReferences_when_creatingAnEntry() {
    // Given
    UUID caller = fixture.user().id();
    UUID sessionId = fixture.session(caller, DAY).id();
    UUID exerciseId = exercise(caller, "Old lift");
    UUID issueId =
        service.createIssue(caller, issue(UuidV7.generate(), "Old issue"), CLIENT_AT, null).getId();
    jdbc.update("UPDATE workout_sessions SET deleted_at = ? WHERE id = ?", DELETED_AT, sessionId);
    jdbc.update("UPDATE exercises SET deleted_at = ? WHERE id = ?", DELETED_AT, exerciseId);
    jdbc.update("UPDATE symptom_issues SET deleted_at = ? WHERE id = ?", DELETED_AT, issueId);
    entityManager.clear();
    UUID entryId = UuidV7.generate();

    // When
    service.createEntry(caller, entry(entryId, sessionId, exerciseId, issueId), CLIENT_AT, null);

    // Then: the three links remain in their named database columns.
    assertThat(
            jdbc.queryForMap(
                """
        SELECT related_session_id, related_exercise_id, issue_id
        FROM symptom_entries WHERE id = ?
        """,
                entryId))
        .containsEntry("related_session_id", sessionId)
        .containsEntry("related_exercise_id", exerciseId)
        .containsEntry("issue_id", issueId);
  }

  @Test
  void should_refuseForeignEntryAndIssueTargets_before_updateOrDelete() {
    // Given
    UUID caller = fixture.user().id();
    UUID other = fixture.user().id();
    SymptomIssue foreignIssue =
        service.createIssue(other, issue(UuidV7.generate(), "Private issue"), CLIENT_AT, null);
    SymptomEntry foreignEntry =
        service.createEntry(other, entry(UuidV7.generate(), null, null, null), CLIENT_AT, null);

    // When/Then: none of the four operations changes the other owner's rows.
    assertForbidden(
        () ->
            service.updateEntry(
                caller,
                foreignEntry.getId(),
                foreignEntry.getVersion(),
                entry(foreignEntry.getId(), null, null, null),
                CLIENT_AT,
                null));
    assertForbidden(
        () ->
            service.deleteEntry(
                caller, foreignEntry.getId(), foreignEntry.getVersion(), CLIENT_AT, null));
    assertForbidden(
        () ->
            service.updateIssue(
                caller,
                foreignIssue.getId(),
                foreignIssue.getVersion(),
                issue(foreignIssue.getId(), "Changed"),
                CLIENT_AT,
                null));
    assertForbidden(
        () ->
            service.deleteIssue(
                caller, foreignIssue.getId(), foreignIssue.getVersion(), CLIENT_AT, null));
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at FROM symptom_entries WHERE id = ?",
                Timestamp.class,
                foreignEntry.getId()))
        .isNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at FROM symptom_issues WHERE id = ?",
                Timestamp.class,
                foreignIssue.getId()))
        .isNull();
  }

  @Test
  void should_updateAndSoftDeleteBothTypes_withoutClearingADeletedIssueLink() {
    // Given
    UUID caller = fixture.user().id();
    SymptomIssue issue =
        service.createIssue(caller, issue(UuidV7.generate(), "Knee"), CLIENT_AT, null);
    SymptomEntry entry =
        service.createEntry(
            caller, entry(UuidV7.generate(), null, null, issue.getId()), CLIENT_AT, null);

    // When
    SymptomIssue changedIssue =
        service.updateIssue(
            caller,
            issue.getId(),
            issue.getVersion(),
            issue(issue.getId(), "Knee improving"),
            CLIENT_AT,
            null);
    SymptomEntry changedEntry =
        service.updateEntry(
            caller,
            entry.getId(),
            entry.getVersion(),
            entry(entry.getId(), null, null, issue.getId()),
            CLIENT_AT,
            null);
    service.deleteIssue(caller, issue.getId(), changedIssue.getVersion(), CLIENT_AT, null);
    service.deleteEntry(caller, entry.getId(), changedEntry.getVersion(), CLIENT_AT, null);

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM symptom_issues WHERE id = ?",
                Boolean.class,
                issue.getId()))
        .isTrue();
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM symptom_entries WHERE id = ?",
                Boolean.class,
                entry.getId()))
        .isTrue();
    assertThat(
            jdbc.queryForObject(
                "SELECT issue_id FROM symptom_entries WHERE id = ?", UUID.class, entry.getId()))
        .isEqualTo(issue.getId());
  }

  private void assertNoEntry(UUID id) {
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM symptom_entries WHERE id = ?", Long.class, id))
        .isZero();
  }

  private static void assertForbidden(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
    assertThatThrownBy(operation)
        .isInstanceOfSatisfying(
            SymptomWriteRefusalException.class,
            refusal -> assertThat(refusal.reason()).isEqualTo(ConflictReason.FORBIDDEN));
  }

  private UUID exercise(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source)
        VALUES (?, ?, ?, ?, 'USER')
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT));
    return id;
  }

  private static SymptomEntryPayload entry(UUID id, UUID sessionId, UUID exerciseId, UUID issueId) {
    return new SymptomEntryPayload(
        id,
        DAY,
        "KNEE_LEFT",
        (short) 4,
        "After training",
        sessionId,
        exerciseId,
        null,
        issueId,
        null,
        null,
        null,
        null);
  }

  private static SymptomIssuePayload issue(UUID id, String title) {
    return new SymptomIssuePayload(id, title, null, DAY, null, null, null, null, null);
  }
}
