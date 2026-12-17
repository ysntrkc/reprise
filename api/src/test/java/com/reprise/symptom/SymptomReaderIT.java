package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.security.crypto.FieldDecryptionException;

@Transactional
class SymptomReaderIT extends AbstractIntegrationTest {

  private static final Instant CLIENT_AT = Instant.parse("2026-09-20T12:00:00Z");

  @Autowired private SymptomReader reader;
  @Autowired private SymptomService service;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;

  @Test
  void should_returnOnlyTheCallerRows_when_twoUsersHaveSymptoms() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    UUID aSession = fixture.session(a, LocalDate.parse("2026-09-10")).id();
    UUID bSession = fixture.session(b, LocalDate.parse("2026-09-10")).id();

    UUID aExercise = createPrivateExercise(a, "A lift");
    UUID bExercise = createPrivateExercise(b, "B lift");

    UUID aIssue =
        service
            .createIssue(
                a,
                new SymptomIssuePayload(
                    UuidV7.generate(),
                    "A issue",
                    "KNEE_LEFT",
                    LocalDate.parse("2026-09-01"),
                    null,
                    null,
                    null,
                    null,
                    null),
                CLIENT_AT,
                null)
            .getId();
    UUID bIssue =
        service
            .createIssue(
                b,
                new SymptomIssuePayload(
                    UuidV7.generate(),
                    "B issue",
                    "CHEST",
                    LocalDate.parse("2026-09-01"),
                    null,
                    null,
                    null,
                    null,
                    null),
                CLIENT_AT,
                null)
            .getId();

    // A early: on start endpoint 2026-09-01
    service.createEntry(
        a,
        new SymptomEntryPayload(
            UuidV7.generate(),
            LocalDate.parse("2026-09-01"),
            "KNEE_LEFT",
            (short) 3,
            "A early",
            aSession,
            aExercise,
            null,
            aIssue,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    // A late: on end endpoint 2026-09-30
    service.createEntry(
        a,
        new SymptomEntryPayload(
            UuidV7.generate(),
            LocalDate.parse("2026-09-20"),
            "KNEE_LEFT",
            (short) 5,
            "A late",
            null,
            null,
            "Custom lift",
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    // A outside: outside range (2026-08-31)
    service.createEntry(
        a,
        new SymptomEntryPayload(
            UuidV7.generate(),
            LocalDate.parse("2026-08-31"),
            "KNEE_LEFT",
            (short) 2,
            "A outside",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    // A tombstone: deleted entry within range (2026-09-15)
    UUID aTombstoneId = UuidV7.generate();
    SymptomEntry aTombstone =
        service.createEntry(
            a,
            new SymptomEntryPayload(
                aTombstoneId,
                LocalDate.parse("2026-09-15"),
                "KNEE_LEFT",
                (short) 4,
                "A deleted",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null),
            CLIENT_AT,
            null);
    service.deleteEntry(a, aTombstoneId, aTombstone.getVersion(), CLIENT_AT, null);

    // B entry: within range (2026-09-15)
    UUID bEntryId = UuidV7.generate();
    service.createEntry(
        b,
        new SymptomEntryPayload(
            bEntryId,
            LocalDate.parse("2026-09-15"),
            "CHEST",
            (short) 6,
            "B entry",
            bSession,
            bExercise,
            null,
            bIssue,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    // When
    List<SymptomExportEntry> rows =
        reader.exportEntries(a, LocalDate.parse("2026-09-01"), LocalDate.parse("2026-09-20"));
    List<SymptomExportIssue> issues = reader.exportIssues(a);

    // Then
    assertThat(rows)
        .extracting(SymptomExportEntry::description)
        .containsExactly("A early", "A late");
    assertThat(issues).extracting(SymptomExportIssue::title).containsExactly("A issue");
    assertThat(rows).extracting(SymptomExportEntry::relatedSessionId).doesNotContain(bSession);
    assertThat(rows).extracting(SymptomExportEntry::relatedExerciseId).doesNotContain(bExercise);
    assertThat(rows).extracting(SymptomExportEntry::id).doesNotContain(bEntryId, aTombstoneId);
    assertThat(issues).extracting(SymptomExportIssue::id).doesNotContain(bIssue);
  }

  @Test
  void should_excludeDeletedIssueWhileKeepingEntryLink_when_issueIsDeleted() {
    // Given
    UUID caller = fixture.user().id();
    UUID second = fixture.user().id();

    UUID issueId = UuidV7.generate();
    SymptomIssue issue =
        service.createIssue(
            caller,
            new SymptomIssuePayload(
                issueId,
                "To be deleted",
                "KNEE_LEFT",
                LocalDate.parse("2026-09-01"),
                null,
                null,
                null,
                null,
                null),
            CLIENT_AT,
            null);

    UUID entryId = UuidV7.generate();
    service.createEntry(
        caller,
        new SymptomEntryPayload(
            entryId,
            LocalDate.parse("2026-09-05"),
            "KNEE_LEFT",
            (short) 4,
            "Linked to deleted issue",
            null,
            null,
            null,
            issueId,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    service.deleteIssue(caller, issueId, issue.getVersion(), CLIENT_AT, null);

    UUID secondIssueId =
        service
            .createIssue(
                second,
                new SymptomIssuePayload(
                    UuidV7.generate(),
                    "Second user issue",
                    "CHEST",
                    LocalDate.parse("2026-09-01"),
                    null,
                    null,
                    null,
                    null,
                    null),
                CLIENT_AT,
                null)
            .getId();

    // When
    List<SymptomExportIssue> issues = reader.exportIssues(caller);
    List<SymptomExportEntry> entries = reader.exportEntries(caller, null, null);

    // Then
    assertThat(issues).extracting(SymptomExportIssue::id).doesNotContain(issueId, secondIssueId);
    assertThat(entries)
        .filteredOn(e -> e.id().equals(entryId))
        .singleElement()
        .satisfies(e -> assertThat(e.issueId()).isEqualTo(issueId));
  }

  @Test
  void should_propagateFieldDecryptionException_when_entryCiphertextIsCorrupt() {
    // Given
    UUID caller = fixture.user().id();
    UUID second = fixture.user().id();
    UUID entryId = UuidV7.generate();
    service.createEntry(
        caller,
        new SymptomEntryPayload(
            entryId,
            LocalDate.parse("2026-09-10"),
            "KNEE_LEFT",
            (short) 4,
            "Valid description",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    service.createEntry(
        second,
        new SymptomEntryPayload(
            UuidV7.generate(),
            LocalDate.parse("2026-09-10"),
            "CHEST",
            (short) 3,
            "Second user text",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    jdbc.update(
        "UPDATE symptom_entries SET description_encrypted = ? WHERE id = ?",
        new byte[] {1, 1},
        entryId);
    entityManager.clear();

    // When / Then
    assertThatThrownBy(() -> reader.exportEntries(caller, null, null))
        .satisfies(ex -> assertThat(FieldDecryptionException.inCauseChain(ex)).isTrue());
  }

  @Test
  void should_propagateFieldDecryptionException_when_issueCiphertextIsCorrupt() {
    // Given
    UUID caller = fixture.user().id();
    UUID second = fixture.user().id();
    UUID issueId =
        service
            .createIssue(
                caller,
                new SymptomIssuePayload(
                    UuidV7.generate(),
                    "Valid issue",
                    "KNEE_LEFT",
                    LocalDate.parse("2026-09-01"),
                    null,
                    null,
                    null,
                    null,
                    null),
                CLIENT_AT,
                null)
            .getId();

    service.createIssue(
        second,
        new SymptomIssuePayload(
            UuidV7.generate(),
            "Second user issue",
            "CHEST",
            LocalDate.parse("2026-09-01"),
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    jdbc.update(
        "UPDATE symptom_issues SET title_encrypted = ? WHERE id = ?", new byte[] {1, 1}, issueId);
    entityManager.clear();

    // When / Then
    assertThatThrownBy(() -> reader.exportIssues(caller))
        .satisfies(ex -> assertThat(FieldDecryptionException.inCauseChain(ex)).isTrue());
  }

  @Test
  void should_excludeTombstonedEntry_when_entryIsDeleted() {
    // Given
    UUID caller = fixture.user().id();
    UUID second = fixture.user().id();

    UUID activeId = UuidV7.generate();
    service.createEntry(
        caller,
        new SymptomEntryPayload(
            activeId,
            LocalDate.parse("2026-09-10"),
            "KNEE_LEFT",
            (short) 3,
            "Active entry",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    UUID deletedId = UuidV7.generate();
    SymptomEntry deletedEntry =
        service.createEntry(
            caller,
            new SymptomEntryPayload(
                deletedId,
                LocalDate.parse("2026-09-12"),
                "KNEE_LEFT",
                (short) 4,
                "Deleted entry",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null),
            CLIENT_AT,
            null);
    service.deleteEntry(caller, deletedId, deletedEntry.getVersion(), CLIENT_AT, null);

    UUID secondEntryId = UuidV7.generate();
    service.createEntry(
        second,
        new SymptomEntryPayload(
            secondEntryId,
            LocalDate.parse("2026-09-10"),
            "CHEST",
            (short) 5,
            "Second user entry",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    // When
    List<SymptomExportEntry> entries = reader.exportEntries(caller, null, null);

    // Then
    assertThat(entries)
        .extracting(SymptomExportEntry::id)
        .contains(activeId)
        .doesNotContain(deletedId, secondEntryId);
  }

  @Test
  void should_filterByInclusiveDateBounds_when_fromAndToSupplied() {
    // Given
    UUID caller = fixture.user().id();
    UUID second = fixture.user().id();

    service.createEntry(
        caller,
        new SymptomEntryPayload(
            UuidV7.generate(),
            LocalDate.parse("2026-09-01"),
            "KNEE_LEFT",
            (short) 1,
            "Day 1",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);
    service.createEntry(
        caller,
        new SymptomEntryPayload(
            UuidV7.generate(),
            LocalDate.parse("2026-09-15"),
            "KNEE_LEFT",
            (short) 2,
            "Day 15",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);
    service.createEntry(
        caller,
        new SymptomEntryPayload(
            UuidV7.generate(),
            LocalDate.parse("2026-09-20"),
            "KNEE_LEFT",
            (short) 3,
            "Day 30",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    service.createEntry(
        second,
        new SymptomEntryPayload(
            UuidV7.generate(),
            LocalDate.parse("2026-09-15"),
            "CHEST",
            (short) 5,
            "Second user",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);

    // When: from only
    List<SymptomExportEntry> fromOnly =
        reader.exportEntries(caller, LocalDate.parse("2026-09-15"), null);
    // When: to only
    List<SymptomExportEntry> toOnly =
        reader.exportEntries(caller, null, LocalDate.parse("2026-09-15"));

    // Then
    assertThat(fromOnly)
        .extracting(SymptomExportEntry::description)
        .containsExactly("Day 15", "Day 30");
    assertThat(toOnly)
        .extracting(SymptomExportEntry::description)
        .containsExactly("Day 1", "Day 15");
  }

  private UUID createPrivateExercise(UUID ownerId, String name) {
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
}
