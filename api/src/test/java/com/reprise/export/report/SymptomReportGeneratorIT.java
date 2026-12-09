package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.security.crypto.FieldCipher;

@Transactional
class SymptomReportGeneratorIT extends AbstractIntegrationTest {

  @Autowired private SymptomReportGenerator generator;
  @Autowired private FieldCipher cipher;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_generatePdfReportWithTrainingContextAndOwnerScoping_when_twoUsersExist()
      throws IOException {
    // Given: two users A and B
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    // User A issues (Open knee and Resolved shoulder)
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

    // User A exercises
    UUID aBenchPress = createPrivateExercise(a, "A Bench Press", false);

    // User A sessions:
    // Session on 2026-09-10 with:
    // - warmup set (weight 20 kg, reps 10, set_type=WARMUP, is_completed=true)
    // - completed working set (weight 50 kg, reps 8, set_type=NORMAL, is_completed=true)
    // - incomplete working set (weight 55 kg, reps 6, set_type=NORMAL, is_completed=false)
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
                  ex.fullSet(0, 10, "20.0").withType("WARMUP").withCompleted(true);
                  ex.fullSet(1, 8, "50.0").withCompleted(true);
                  ex.fullSet(2, 6, "55.0").withCompleted(false);
                  return ex;
                })
            .id();

    // User A entries:
    // Entry 1 in Open Knee linked to aLiveSession and aBenchPress
    insertEntry(
        a,
        LocalDate.parse("2026-09-10"),
        "KNEE_LEFT",
        (short) 4,
        "A Knee patellar ache",
        aOpenIssue,
        aLiveSession,
        aBenchPress,
        null,
        null);

    // Entry 2 in Resolved Shoulder
    insertEntry(
        a,
        LocalDate.parse("2026-09-12"),
        "SHOULDER_RIGHT",
        (short) 3,
        "A Shoulder twinge",
        aResolvedIssue,
        null,
        null,
        null,
        null);

    // Entry 3: Standalone entry
    insertEntry(
        a,
        LocalDate.parse("2026-09-20"),
        "LOWER_BACK",
        (short) 1,
        "A Back tightness",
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
                  ex.fullSet(0, 10, "100.0").withCompleted(true);
                  return ex;
                })
            .id();
    insertEntry(
        b, liveDay, "CHEST", (short) 6, "B PRIVATE ENTRY", bIssue, bSession, bExercise, null, null);

    // When: User A generates PDF report for 2026-09-05 to 2026-09-25
    LocalDate from = LocalDate.parse("2026-09-05");
    LocalDate to = LocalDate.parse("2026-09-25");
    byte[] pdfBytes = generator.generate(a, from, to);
    String text = extractText(pdfBytes);

    // Then: PDF header magic
    assertThat(new String(pdfBytes, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");

    // Header date range
    assertThat(text).contains("2026-09-05 to 2026-09-25");

    // Section ordering
    assertThat(text.indexOf("Severity by region")).isLessThan(text.indexOf("Issues"));
    assertThat(text.indexOf("Issues")).isLessThan(text.indexOf("Standalone symptoms"));

    // Chart region labels
    assertThat(text).contains("Left knee", "Right shoulder", "Lower back");

    // Issue ordering: open before resolved
    assertThat(text.indexOf("A Open Knee")).isLessThan(text.indexOf("A Resolved Shoulder"));

    // A's linked set line must contain exactly the completed non-warm-up sets (50 kg);
    // warm-up (20 kg) and incomplete (55 kg) weights must be absent.
    assertThat(text).contains("A Bench Press", "50 kg \u00d7 8");
    assertThat(text).doesNotContain("20 kg");
    assertThat(text).doesNotContain("55 kg");

    // Standalone symptom is present
    assertThat(text).contains("A Back tightness");

    // Second user B's data must NEVER appear
    assertThat(text).doesNotContain("B PRIVATE ISSUE");
    assertThat(text).doesNotContain("B PRIVATE ENTRY");
    assertThat(text).doesNotContain("B PRIVATE EXERCISE");
    assertThat(text).doesNotContain("100 kg");
    assertThat(text).doesNotContain("Chest");
  }

  @Test
  void should_sayAllHistoryAndNeverNull_when_reportHasNoBounds() throws IOException {
    // Given: user with an entry and an issue
    UUID a = fixture.user().id();
    fixture.user(); // second user B per J3
    UUID issue =
        insertIssue(a, "A Knee Sprain", "KNEE_LEFT", LocalDate.parse("2026-09-01"), null, null);
    insertEntry(
        a,
        LocalDate.parse("2026-09-10"),
        "KNEE_LEFT",
        (short) 3,
        "A Sprain ache",
        issue,
        null,
        null,
        null,
        null);

    // When: unbounded PDF export
    byte[] pdfBytes = generator.generate(a, null, null);
    String text = extractText(pdfBytes);

    // Then: prints 'All history' and does not print 'null'
    assertThat(text).contains("All history");
    assertThat(text).doesNotContain("null");
  }

  private static String extractText(byte[] bytes) throws IOException {
    try (PDDocument document = Loader.loadPDF(bytes)) {
      return new PDFTextStripper().getText(document);
    }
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
