package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.export.report.SymptomReportModel.EntryLine;
import com.reprise.export.report.SymptomReportModel.IssueSection;
import com.reprise.export.report.SymptomReportModel.RegionChart;
import com.reprise.security.crypto.FieldCipher;

@Transactional
class SymptomReportServiceIT extends AbstractIntegrationTest {

  @Autowired private SymptomReportService service;
  @Autowired private FieldCipher cipher;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_assembleOwnerReportWithTrainingContext_when_twoUsersExist() {
    // Given: two users A and B
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    // User A issues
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

    // User A exercises
    UUID aBenchPress = createPrivateExercise(a, "A Bench Press", false);

    // User A sessions:
    // 1. Live session in range (2026-09-10) with completed working sets for A Bench Press
    LocalDate liveDay = LocalDate.parse("2026-09-10");
    UUID aLiveSession =
        fixture
            .session(a, liveDay)
            .withStartedAt(liveDay.atStartOfDay().toInstant(java.time.ZoneOffset.UTC))
            .withCompletedAt(liveDay.atTime(1, 0).toInstant(java.time.ZoneOffset.UTC))
            .withStatus("COMPLETED")
            .withExercise(
                aBenchPress,
                0,
                ex -> {
                  ex.fullSet(0, 8, "50.0").withPerSide(false).withCompleted(true);
                  return ex;
                })
            .id();

    // 2. Tombstoned session (2026-09-05) soft-deleted
    UUID aDeletedSession = fixture.session(a, LocalDate.parse("2026-09-05")).id();
    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(Instant.parse("2026-09-20T00:00:00Z")),
        aDeletedSession);

    // 3. Live session outside range (2026-09-02)
    UUID aOutRangeSession = fixture.session(a, LocalDate.parse("2026-09-02")).id();

    // User A entries:
    // Entry 1 (Open Knee, live session in range, A Bench Press)
    insertEntry(
        a,
        LocalDate.parse("2026-09-10"),
        "KNEE_LEFT",
        (short) 4,
        "A Knee pain",
        aOpenIssue,
        aLiveSession,
        aBenchPress,
        null,
        null);

    // Entry 2 (Resolved Shoulder, deleted session) -> "Session deleted"
    insertEntry(
        a,
        LocalDate.parse("2026-09-12"),
        "SHOULDER_RIGHT",
        (short) 3,
        "A Shoulder twinge",
        aResolvedIssue,
        aDeletedSession,
        null,
        "Overhead Press",
        null);

    // Entry 3 (Deleted issue, live session outside range) -> standalone, "Session on 2026-09-02
    // (not in this report's range)"
    insertEntry(
        a,
        LocalDate.parse("2026-09-16"),
        "ELBOW_LEFT",
        (short) 2,
        "A Elbow soreness",
        aDeletedIssue,
        aOutRangeSession,
        null,
        "Triceps",
        null);

    // Entry 4 (True standalone, no session link)
    insertEntry(
        a,
        LocalDate.parse("2026-09-20"),
        "LOWER_BACK",
        (short) 1,
        "A Back ache",
        null,
        null,
        null,
        null,
        null);

    // Second user B fixture: entries, issues, sessions and private exercises
    UUID bExercise = createPrivateExercise(b, "B PRIVATE EXERCISE", false);
    UUID bIssue =
        insertIssue(b, "B PRIVATE ISSUE", "CHEST", LocalDate.parse("2026-09-01"), null, null);
    UUID bSession =
        fixture
            .session(b, liveDay)
            .withStartedAt(liveDay.atStartOfDay().toInstant(java.time.ZoneOffset.UTC))
            .withCompletedAt(liveDay.atTime(1, 0).toInstant(java.time.ZoneOffset.UTC))
            .withStatus("COMPLETED")
            .withExercise(
                bExercise,
                0,
                ex -> {
                  ex.fullSet(0, 10, "100.0").withPerSide(false).withCompleted(true);
                  return ex;
                })
            .id();
    insertEntry(
        b, liveDay, "CHEST", (short) 6, "B PRIVATE ENTRY", bIssue, bSession, bExercise, null, null);

    // When: report for user A from 2026-09-05 to 2026-09-25
    LocalDate from = LocalDate.parse("2026-09-05");
    LocalDate to = LocalDate.parse("2026-09-25");
    SymptomReportModel report = service.report(a, from, to);

    // Then: header range
    assertThat(report.header().range()).isEqualTo("2026-09-05 to 2026-09-25");

    // Issues: open before resolved
    assertThat(report.issues())
        .extracting(IssueSection::title)
        .containsExactly("A Open Knee", "A Resolved Shoulder");

    // Training context for A's entries:
    // Entry 1 has live in-range session working sets
    EntryLine entry1 = report.issues().get(0).entries().getFirst();
    assertThat(entry1.trainingContext()).isEqualTo("A Bench Press — 50 kg × 8");

    // Entry 2 has tombstoned session
    EntryLine entry2 = report.issues().get(1).entries().getFirst();
    assertThat(entry2.trainingContext()).isEqualTo("Session deleted");

    // Standalone: contains deleted issue entry and true standalone entry
    assertThat(report.standalone())
        .extracting(EntryLine::description)
        .containsExactly("A Elbow soreness", "A Back ache");

    // Entry 3 has live session outside range
    EntryLine entry3 = report.standalone().get(0);
    assertThat(entry3.trainingContext())
        .isEqualTo("Session on 2026-09-02 (not in this report's range)");

    // Entry 4 has no session link
    EntryLine entry4 = report.standalone().get(1);
    assertThat(entry4.trainingContext()).isEmpty();

    // Charts: contains A's regions, does not contain B's region ("Chest")
    assertThat(report.charts())
        .extracting(RegionChart::region)
        .contains("Left knee", "Right shoulder", "Left elbow", "Lower back")
        .doesNotContain("Chest");

    // Assert second user B's names, text, and entries never appear
    assertThat(report.issues()).extracting(IssueSection::title).doesNotContain("B PRIVATE ISSUE");
    assertThat(report.standalone())
        .extracting(EntryLine::description)
        .doesNotContain("B PRIVATE ENTRY");
    assertThat(report.issues().get(0).entries())
        .extracting(EntryLine::description)
        .doesNotContain("B PRIVATE ENTRY");
    assertThat(report.issues().get(1).entries())
        .extracting(EntryLine::description)
        .doesNotContain("B PRIVATE ENTRY");
    assertThat(report.issues().get(0).entries())
        .extracting(EntryLine::trainingContext)
        .noneMatch(ctx -> ctx.contains("B PRIVATE EXERCISE"));
    assertThat(report.issues().get(1).entries())
        .extracting(EntryLine::trainingContext)
        .noneMatch(ctx -> ctx.contains("B PRIVATE EXERCISE"));
    assertThat(report.standalone())
        .extracting(EntryLine::trainingContext)
        .noneMatch(ctx -> ctx.contains("B PRIVATE EXERCISE"));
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
