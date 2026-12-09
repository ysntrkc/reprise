package com.reprise.export;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.InvalidRequestException;
import com.reprise.security.crypto.FieldCipher;

@Transactional
class SymptomExportIT extends AbstractIntegrationTest {

  @Autowired private SymptomExportService service;
  @Autowired private FieldCipher cipher;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_exportOwnedSymptomsAsRowsAndFlatCsvAndJson_when_twoUsersExist() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    UUID aOpenIssue =
        insertIssue(a, "A Open Knee", "KNEE_LEFT", LocalDate.parse("2026-09-01"), null, null);
    UUID aResolvedIssue =
        insertIssue(
            a,
            "A Resolved Shoulder",
            "SHOULDER_RIGHT",
            LocalDate.parse("2026-09-01"),
            LocalDate.parse("2026-09-15"),
            null);
    UUID aDeletedIssue =
        insertIssue(
            a,
            "A Tombstoned Elbow",
            "ELBOW_LEFT",
            LocalDate.parse("2026-09-01"),
            null,
            Instant.parse("2026-09-10T00:00:00Z"));

    UUID aLiveSession = fixture.session(a, LocalDate.parse("2026-09-10")).id();
    UUID aDeletedSession = fixture.session(a, LocalDate.parse("2026-09-05")).id();
    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(Instant.parse("2026-09-20T00:00:00Z")),
        aDeletedSession);

    UUID aLiveExercise = createPrivateExercise(a, "A Bench Press", false);
    UUID aDeletedExercise = createPrivateExercise(a, "A Deleted Squat", true);

    UUID aEntry1 =
        insertEntry(
            a,
            LocalDate.parse("2026-09-05"),
            "KNEE_LEFT",
            (short) 3,
            "A Knee pain",
            aOpenIssue,
            aLiveSession,
            aDeletedExercise,
            null,
            null);
    UUID aEntry2 =
        insertEntry(
            a,
            LocalDate.parse("2026-09-12"),
            "SHOULDER_RIGHT",
            (short) 5,
            "A Shoulder impingement",
            aResolvedIssue,
            aDeletedSession,
            null,
            "Overhead Press",
            null);
    UUID aEntry3 =
        insertEntry(
            a,
            LocalDate.parse("2026-09-16"),
            "ELBOW_LEFT",
            (short) 2,
            "A Elbow stiffness",
            aDeletedIssue,
            null,
            null,
            null,
            null);
    UUID aEntry4 =
        insertEntry(
            a,
            LocalDate.parse("2026-09-20"),
            "LOWER_BACK",
            (short) 1,
            "A Mild back ache",
            null,
            null,
            null,
            null,
            null);

    // Second user B fixture
    LocalDate bDay = LocalDate.parse("2026-09-10");
    UUID bSession = fixture.session(b, bDay).id();
    UUID bExercise = createPrivateExercise(b, "B PRIVATE EXERCISE", false);
    UUID bIssue =
        insertIssue(b, "B PRIVATE ISSUE", "CHEST", LocalDate.parse("2026-09-01"), null, null);
    UUID bEntry =
        insertEntry(
            b,
            bDay,
            "CHEST",
            (short) 6,
            "B PRIVATE ENTRY",
            bIssue,
            bSession,
            bExercise,
            null,
            null);

    // When
    List<SymptomExportRow> rows = service.rows(a, null, null);
    byte[] csvBytes = service.generateFlat(a, ExportFormat.CSV, null, null);
    byte[] jsonBytes = service.generateFlat(a, ExportFormat.JSON, null, null);

    // Then
    assertThat(rows).hasSize(4);
    assertThat(rows)
        .extracting(SymptomExportRow::issueStatus)
        .containsExactly("OPEN", "RESOLVED", "DELETED", "");
    assertThat(rows)
        .extracting(SymptomExportRow::issueTitle)
        .containsExactly("A Open Knee", "A Resolved Shoulder", "", "");
    assertThat(rows)
        .extracting(SymptomExportRow::description)
        .containsExactly(
            "A Knee pain", "A Shoulder impingement", "A Elbow stiffness", "A Mild back ache");
    assertThat(rows)
        .extracting(SymptomExportRow::exerciseName)
        .containsExactly("A Deleted Squat", "Overhead Press", "", "");
    assertThat(rows)
        .extracting(SymptomExportRow::sessionPerformedOn)
        .containsExactly(LocalDate.parse("2026-09-10"), LocalDate.parse("2026-09-05"), null, null);

    // Prove absence of second user B's data
    assertThat(rows)
        .extracting(SymptomExportRow::exerciseName)
        .doesNotContain("B PRIVATE EXERCISE");
    assertThat(rows).extracting(SymptomExportRow::description).doesNotContain("B PRIVATE ENTRY");
    assertThat(rows).extracting(SymptomExportRow::issueTitle).doesNotContain("B PRIVATE ISSUE");
    assertThat(rows).extracting(SymptomExportRow::relatedSessionId).doesNotContain(bSession);
    assertThat(rows).extracting(SymptomExportRow::relatedExerciseId).doesNotContain(bExercise);
    assertThat(rows).extracting(SymptomExportRow::issueId).doesNotContain(bIssue);

    // CSV format assertions
    String csv = new String(csvBytes, UTF_8);
    assertThat(csv)
        .startsWith(
            "occurred_on,body_region,severity,description,issue_title,issue_status,"
                + "issue_opened_on,issue_resolved_on,session_performed_on,exercise_name\r\n");
    assertThat(csv)
        .contains("OPEN")
        .contains("RESOLVED")
        .contains("DELETED")
        .contains("A Deleted Squat")
        .contains("Overhead Press")
        .contains("A Knee pain")
        .doesNotContain("B PRIVATE");

    // JSON format assertions
    String json = new String(jsonBytes, UTF_8);
    assertThat(json)
        .contains("\"schemaVersion\":1")
        .contains("\"symptoms\":")
        .contains("A Deleted Squat")
        .contains("Overhead Press")
        .contains("OPEN")
        .contains("RESOLVED")
        .contains("DELETED")
        .doesNotContain("B PRIVATE");
  }

  @Test
  void should_leaveForeignLinkCellsEmpty_when_exportingAnotherOwnersIds() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    LocalDate bDay = LocalDate.parse("2026-09-10");
    UUID bSession = fixture.session(b, bDay).id();
    UUID bExercise = createPrivateExercise(b, "B PRIVATE EXERCISE", false);
    UUID bIssue =
        insertIssue(b, "B PRIVATE ISSUE", "CHEST", LocalDate.parse("2026-09-01"), null, null);

    insertEntry(
        b, bDay, "CHEST", (short) 5, "B PRIVATE ENTRY", bIssue, bSession, bExercise, null, null);

    // Entry owned by A but pointing at B's session, exercise, and issue
    insertEntry(
        a,
        LocalDate.parse("2026-09-15"),
        "KNEE_LEFT",
        (short) 4,
        "A Entry linking foreign IDs",
        bIssue,
        bSession,
        bExercise,
        null,
        null);

    // When
    List<SymptomExportRow> rows = service.rows(a, null, null);

    // Then
    assertThat(rows)
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.exerciseName()).isEmpty();
              assertThat(row.sessionPerformedOn()).isNull();
              assertThat(row.issueTitle()).isEmpty();
              assertThat(row.issueStatus()).isEqualTo("DELETED");
            });

    assertThat(rows)
        .extracting(SymptomExportRow::exerciseName)
        .doesNotContain("B PRIVATE EXERCISE");
    assertThat(rows).extracting(SymptomExportRow::sessionPerformedOn).doesNotContain(bDay);
    assertThat(new String(service.generateFlat(a, ExportFormat.CSV, null, null), UTF_8))
        .contains("occurred_on,body_region,severity,description,issue_title,issue_status,")
        .doesNotContain("B PRIVATE");
    assertThat(new String(service.generateFlat(a, ExportFormat.JSON, null, null), UTF_8))
        .doesNotContain("B PRIVATE");
  }

  @Test
  void should_filterRowsByDateRange_when_boundsSupplied() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    insertEntry(
        a,
        LocalDate.parse("2026-09-01"),
        "KNEE_LEFT",
        (short) 1,
        "A Day 1",
        null,
        null,
        null,
        null,
        null);
    insertEntry(
        a,
        LocalDate.parse("2026-09-10"),
        "KNEE_LEFT",
        (short) 2,
        "A Day 10",
        null,
        null,
        null,
        null,
        null);
    insertEntry(
        a,
        LocalDate.parse("2026-09-20"),
        "KNEE_LEFT",
        (short) 3,
        "A Day 20",
        null,
        null,
        null,
        null,
        null);

    insertEntry(
        b,
        LocalDate.parse("2026-09-10"),
        "CHEST",
        (short) 4,
        "B Day 10",
        null,
        null,
        null,
        null,
        null);

    // When
    List<SymptomExportRow> filtered =
        service.rows(a, LocalDate.parse("2026-09-05"), LocalDate.parse("2026-09-15"));

    // Then
    assertThat(filtered)
        .extracting(SymptomExportRow::description)
        .containsExactly("A Day 10")
        .doesNotContain("B Day 10");
  }

  @Test
  void should_rejectPdf_when_generatingFlat() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    insertEntry(
        b,
        LocalDate.parse("2026-09-10"),
        "CHEST",
        (short) 4,
        "B Day 10",
        null,
        null,
        null,
        null,
        null);

    // When / Then
    assertThatThrownBy(() -> service.generateFlat(a, ExportFormat.PDF, null, null))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("PDF is not a flat export format");
  }

  private UUID createPrivateExercise(UUID ownerId, String name, boolean deleted) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source, deleted_at)
        VALUES (?, ?, ?, ?, 'USER', ?)
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT),
        deleted ? Timestamp.from(Instant.parse("2026-09-01T00:00:00Z")) : null);
    return id;
  }

  private UUID insertIssue(
      UUID userId,
      String title,
      String bodyRegion,
      LocalDate openedOn,
      LocalDate resolvedOn,
      Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO symptom_issues (
            id, user_id, title_encrypted, body_region, opened_on, resolved_on, deleted_at)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """,
        id,
        userId,
        cipher.encrypt(title),
        bodyRegion,
        openedOn,
        resolvedOn,
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }

  private UUID insertEntry(
      UUID userId,
      LocalDate occurredOn,
      String bodyRegion,
      short severity,
      String description,
      UUID issueId,
      UUID relatedSessionId,
      UUID relatedExerciseId,
      String customExerciseName,
      Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO symptom_entries (
            id, user_id, occurred_on, body_region, severity,
            description_encrypted, issue_id, related_session_id, related_exercise_id,
            custom_exercise_name_encrypted, deleted_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        id,
        userId,
        occurredOn,
        bodyRegion,
        severity,
        cipher.encrypt(description),
        issueId,
        relatedSessionId,
        relatedExerciseId,
        cipher.encrypt(customExerciseName),
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }
}
