package com.reprise.export;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.security.CurrentUser;
import com.reprise.security.crypto.FieldCipher;
import com.reprise.user.Role;

@Transactional
@AutoConfigureMockMvc
class SymptomExportControllerIT extends AbstractIntegrationTest {

  private static final String ENDPOINT = "/api/v1/export/symptoms";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private FieldCipher cipher;
  @Autowired private EntityManager entityManager;

  @Test
  void should_exportOwnedSymptomsAsCsvAndJson_when_twoUsersExist() throws Exception {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    UUID aOpenIssue =
        insertIssue(a, "A Open Knee", "KNEE_LEFT", LocalDate.parse("2026-09-01"), null, null);
    UUID aLiveSession = fixture.session(a, LocalDate.parse("2026-09-10")).id();
    UUID aLiveExercise = createPrivateExercise(a, "A Bench Press", false);

    insertEntry(
        a,
        LocalDate.parse("2026-09-05"),
        "KNEE_LEFT",
        (short) 3,
        "A Knee pain",
        aOpenIssue,
        aLiveSession,
        aLiveExercise,
        null,
        null);
    insertEntry(
        a,
        LocalDate.parse("2026-09-12"),
        "SHOULDER_RIGHT",
        (short) 5,
        "A Shoulder impingement",
        null,
        null,
        null,
        "A Custom Dip",
        null);

    // Second user B fixture
    LocalDate bDay = LocalDate.parse("2026-09-11");
    UUID bSession = fixture.session(b, bDay).id();
    UUID bExercise = createPrivateExercise(b, "B PRIVATE EXERCISE", false);
    UUID bIssue =
        insertIssue(b, "B PRIVATE ISSUE", "CHEST", LocalDate.parse("2026-09-02"), null, null);
    insertEntry(
        b, bDay, "CHEST", (short) 6, "B PRIVATE ENTRY", bIssue, bSession, bExercise, null, null);

    // When: User A exports CSV
    var csvResult =
        mockMvc
            .perform(get(ENDPOINT).param("format", "CSV").with(as(a)))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(
                header()
                    .string(
                        "Content-Disposition",
                        "attachment; filename=\"reprise-symptoms-all_all.csv\""))
            .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
            .andReturn();
    String csv = csvResult.getResponse().getContentAsString(UTF_8);

    // And: User A exports JSON
    var jsonResult =
        mockMvc
            .perform(get(ENDPOINT).param("format", "JSON").with(as(a)))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(
                header()
                    .string(
                        "Content-Disposition",
                        "attachment; filename=\"reprise-symptoms-all_all.json\""))
            .andExpect(header().string("Content-Type", "application/json"))
            .andReturn();
    String json = jsonResult.getResponse().getContentAsString(UTF_8);

    // Then: CSV contains A's data and strictly excludes B's data
    assertThat(csv)
        .contains("A Open Knee")
        .contains("A Knee pain")
        .contains("A Shoulder impingement")
        .contains("A Bench Press")
        .contains("2026-09-10")
        .contains("A Custom Dip")
        .doesNotContain("B PRIVATE ISSUE")
        .doesNotContain("B PRIVATE ENTRY")
        .doesNotContain("B PRIVATE EXERCISE")
        .doesNotContain("2026-09-11");

    // And: JSON contains A's data and strictly excludes B's data
    assertThat(json)
        .contains("A Open Knee")
        .contains("A Knee pain")
        .contains("A Shoulder impingement")
        .contains("A Bench Press")
        .contains("2026-09-10")
        .contains("A Custom Dip")
        .doesNotContain("B PRIVATE ISSUE")
        .doesNotContain("B PRIVATE ENTRY")
        .doesNotContain("B PRIVATE EXERCISE")
        .doesNotContain("2026-09-11");
  }

  @Test
  void should_returnOnlyProblemDetail_when_laterCiphertextCannotDecrypt() throws Exception {
    // Given: A valid earlier row and a later row whose ciphertext is corrupted
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    insertEntry(
        a,
        LocalDate.parse("2026-09-01"),
        "KNEE_LEFT",
        (short) 2,
        "A Earlier Valid Description",
        null,
        null,
        null,
        null,
        null);
    UUID laterEntryId =
        insertEntry(
            a,
            LocalDate.parse("2026-09-15"),
            "KNEE_LEFT",
            (short) 4,
            "A Later Description To Corrupt",
            null,
            null,
            null,
            null,
            null);

    // Second user B has entries too
    insertEntry(
        b,
        LocalDate.parse("2026-09-10"),
        "CHEST",
        (short) 5,
        "B Secret Text",
        null,
        null,
        null,
        null,
        null);

    // Corrupt A's later row ciphertext and clear persistence context
    jdbc.update(
        "UPDATE symptom_entries SET description_encrypted = ? WHERE id = ?",
        new byte[] {0x01, 0x02},
        laterEntryId);
    entityManager.clear();

    // When/Then: CSV request returns only 500 Problem Detail, no Content-Disposition,
    // and no partial bytes (no CSV header or earlier description)
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV").with(as(a)))
        .andExpect(status().isInternalServerError())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().doesNotExist("Content-Disposition"))
        .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
        .andExpect(content().string(not(containsString("occurred_on"))))
        .andExpect(content().string(not(containsString("A Earlier Valid Description"))))
        .andExpect(content().string(not(containsString("B Secret Text"))));

    // And: JSON request returns only 500 Problem Detail, no Content-Disposition,
    // and no partial earlier description
    mockMvc
        .perform(get(ENDPOINT).param("format", "JSON").with(as(a)))
        .andExpect(status().isInternalServerError())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().doesNotExist("Content-Disposition"))
        .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
        .andExpect(content().string(not(containsString("A Earlier Valid Description"))))
        .andExpect(content().string(not(containsString("B Secret Text"))));

    // And: PDF request returns only 500 Problem Detail, no Content-Disposition,
    // and no PDF magic or earlier row text
    mockMvc
        .perform(get(ENDPOINT).param("format", "PDF").with(as(a)))
        .andExpect(status().isInternalServerError())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().doesNotExist("Content-Disposition"))
        .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
        .andExpect(content().string(not(containsString("%PDF-"))))
        .andExpect(content().string(not(containsString("A Earlier Valid Description"))))
        .andExpect(content().string(not(containsString("B Secret Text"))));
  }

  @Test
  void should_retainNoStoreHeader_when_queryParametersAreInvalid() throws Exception {
    // Given: A real authenticated user
    UUID a = fixture.user().id();
    fixture.user(); // Second user B in fixture as per J3

    // When/Then: Invalid profile query parameter retains no-store
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV").param("profile", "FULL").with(as(a)))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    // And: Inverted date range retains no-store
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "CSV")
                .param("from", "2026-09-20")
                .param("to", "2026-09-10")
                .with(as(a)))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("from must not be after to"));
  }

  private static RequestPostProcessor as(UUID userId) {
    CurrentUser principal = new CurrentUser(userId, "it-" + userId + "@example.com", Role.USER);
    return authentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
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
