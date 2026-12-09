package com.reprise.export;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.fixture.UserFixture;
import com.reprise.security.JwtService;
import com.reprise.security.crypto.FieldCipher;
import com.reprise.user.Role;

@Transactional
@AutoConfigureMockMvc
class ArchiveControllerIT extends AbstractIntegrationTest {

  @Autowired private Clock clock;
  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;

  // Every row this class seeds is removed on both sides, as the rest of the suite does: a later IT
  // that clears exercises would otherwise trip over another user's routine or session left here.
  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Autowired private JwtService jwtService;
  @Autowired private FieldCipher cipher;
  @Autowired private EntityManager entityManager;

  @Test
  void should_exportAllPersonalDataAsZip_when_twoUsersExist() throws Exception {
    // Given
    UserFixture a = fixture.user();
    UserFixture b = fixture.user();
    String emailA =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, a.id());
    String tokenA = AccessTokens.forStoredUser(jdbc, jwtService, a.id(), emailA, Role.USER);
    String markerA = "USER_A_" + a.id();
    String markerB = "USER_B_" + b.id();

    fixture.place(a.id(), "Place " + markerA);
    fixture.place(b.id(), "Place " + markerB);

    fixture.routine(a.id(), "Routine " + markerA);
    fixture.routine(b.id(), "Routine " + markerB);

    insertCustomExercise(a.id(), "Custom Exercise " + markerA);
    insertCustomExercise(b.id(), "Custom Exercise " + markerB);

    fixture
        .session(a.id(), LocalDate.of(2026, 9, 1))
        .withNote("Session " + markerA)
        .withExercise("Exercise " + markerA, 0, e -> e.withSet(0, 10, "100.0"));
    fixture
        .session(b.id(), LocalDate.of(2026, 9, 1))
        .withNote("Session " + markerB)
        .withExercise("Exercise " + markerB, 0, e -> e.withSet(0, 10, "100.0"));

    fixture.measurement(
        a.id(),
        LocalDate.of(2026, 9, 1),
        new BigDecimal("80.0"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        "Measurement " + markerA);
    fixture.measurement(
        b.id(),
        LocalDate.of(2026, 9, 1),
        new BigDecimal("90.0"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        "Measurement " + markerB);

    UUID issueA = insertIssue(a.id(), "Issue " + markerA, "KNEE_LEFT", LocalDate.of(2026, 9, 1));
    insertEntry(
        a.id(), LocalDate.of(2026, 9, 1), "KNEE_LEFT", (short) 3, "Entry " + markerA, issueA);
    UUID issueB =
        insertIssue(b.id(), "Issue " + markerB, "SHOULDER_RIGHT", LocalDate.of(2026, 9, 1));
    insertEntry(
        b.id(), LocalDate.of(2026, 9, 1), "SHOULDER_RIGHT", (short) 4, "Entry " + markerB, issueB);

    // When
    var result =
        mockMvc
            .perform(get("/api/v1/export/archive").header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().string("Content-Type", "application/zip"))
            .andExpect(
                header()
                    .string(
                        "Content-Disposition",
                        "attachment; filename=\"reprise-archive-"
                            + LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)
                            + ".zip\""))
            .andReturn();

    // Then
    byte[] responseBytes = result.getResponse().getContentAsByteArray();
    Map<String, String> entries = readZip(responseBytes);
    assertThat(entries.keySet())
        .containsExactlyInAnyOrder(
            "manifest.json",
            "profile.json",
            "places.json",
            "routines.json",
            "exercises.json",
            "sessions.json",
            "measurements.json",
            "symptoms.json",
            "symptom-issues.json");

    for (Map.Entry<String, String> entry : entries.entrySet()) {
      assertThat(entry.getValue())
          .as("Entry %s must not contain B's marker", entry.getKey())
          .doesNotContain(markerB)
          .doesNotContain(b.id().toString());
    }

    assertThat(entries.get("manifest.json")).contains("\"schemaVersion\":1");
    assertThat(entries.get("profile.json")).contains(a.id().toString());
    assertThat(entries.get("places.json")).contains("Place " + markerA);
    assertThat(entries.get("routines.json")).contains("Routine " + markerA);
    assertThat(entries.get("exercises.json")).contains("Custom Exercise " + markerA);
    assertThat(entries.get("sessions.json")).contains("Session " + markerA);
    assertThat(entries.get("measurements.json")).contains("Measurement " + markerA);
    assertThat(entries.get("symptoms.json"))
        .contains("Issue " + markerA)
        .contains("Entry " + markerA);
    assertThat(entries.get("symptom-issues.json"))
        .contains("Issue " + markerA)
        .doesNotContain("Issue " + markerB);
  }

  @Test
  void should_returnOnlyProblemDetail_when_laterSymptomDecryptionFails() throws Exception {
    // Given
    UserFixture a = fixture.user();
    UserFixture b = fixture.user();
    String emailA =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, a.id());
    String tokenA = AccessTokens.forStoredUser(jdbc, jwtService, a.id(), emailA, Role.USER);

    insertEntry(
        a.id(),
        LocalDate.of(2026, 9, 1),
        "KNEE_LEFT",
        (short) 2,
        "Valid symptom description A",
        null);

    UUID corruptedEntryId =
        insertEntry(
            a.id(),
            LocalDate.of(2026, 9, 15),
            "KNEE_LEFT",
            (short) 4,
            "Later symptom to corrupt A",
            null);

    insertEntry(
        b.id(), LocalDate.of(2026, 9, 10), "CHEST", (short) 5, "B secret symptom text", null);

    jdbc.update(
        "UPDATE symptom_entries SET description_encrypted = ? WHERE id = ?",
        new byte[] {0x01, 0x02},
        corruptedEntryId);
    entityManager.clear();

    // When
    var result =
        mockMvc
            .perform(get("/api/v1/export/archive").header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isInternalServerError())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().doesNotExist("Content-Disposition"))
            .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
            .andReturn();

    // Then
    byte[] responseBytes = result.getResponse().getContentAsByteArray();
    assertThat(responseBytes).isNotEmpty();
    String responseBody = result.getResponse().getContentAsString(UTF_8);
    assertThat(responseBody)
        .doesNotStartWith("PK")
        .doesNotContain("Valid symptom description A")
        .doesNotContain("B secret symptom text");
  }

  @Test
  void should_returnOnlyProblemDetail_when_issueDecryptionFailsLate() throws Exception {
    // Given the issue title cannot be decrypted after earlier ZIP entries are rendered.
    UserFixture a = fixture.user();
    String emailA =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, a.id());
    String tokenA = AccessTokens.forStoredUser(jdbc, jwtService, a.id(), emailA, Role.USER);
    UUID issueId = insertIssue(a.id(), "Issue to corrupt", "KNEE_LEFT", LocalDate.of(2026, 9, 1));
    jdbc.update(
        "UPDATE symptom_issues SET title_encrypted = ? WHERE id = ?",
        new byte[] {0x01, 0x02},
        issueId);
    entityManager.clear();

    // When the archive is requested, only a problem detail is returned.
    var result =
        mockMvc
            .perform(get("/api/v1/export/archive").header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isInternalServerError())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().doesNotExist("Content-Disposition"))
            .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
            .andReturn();

    // Then no ZIP bytes escape to the caller.
    assertThat(result.getResponse().getContentAsString(UTF_8)).doesNotStartWith("PK");
  }

  @Test
  void should_rejectEveryQueryParameter_when_archiveHasNone() throws Exception {
    // Given
    UserFixture a = fixture.user();
    fixture.user();
    String emailA =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, a.id());
    String tokenA = AccessTokens.forStoredUser(jdbc, jwtService, a.id(), emailA, Role.USER);

    // When / Then
    mockMvc
        .perform(
            get("/api/v1/export/archive")
                .param("anything", "1")
                .header("Authorization", "Bearer " + tokenA))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().doesNotExist("Content-Disposition"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
  }

  @Test
  void should_refuseArchiveCaller_when_unauthenticated() throws Exception {
    // Given / When / Then
    mockMvc.perform(get("/api/v1/export/archive")).andExpect(status().isUnauthorized());
  }

  private static Map<String, String> readZip(byte[] zipBytes) throws IOException {
    Map<String, String> entries = new LinkedHashMap<>();
    try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
      ZipEntry entry;
      while ((entry = zis.getNextEntry()) != null) {
        entries.put(entry.getName(), new String(zis.readAllBytes(), UTF_8));
        zis.closeEntry();
      }
    }
    return entries;
  }

  private UUID insertCustomExercise(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source, deleted_at)
        VALUES (?, ?, ?, ?, 'USER', NULL)
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT));
    return id;
  }

  private UUID insertIssue(UUID userId, String title, String bodyRegion, LocalDate openedOn) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO symptom_issues (
            id, user_id, title_encrypted, body_region, opened_on, resolved_on, deleted_at)
        VALUES (?, ?, ?, ?, ?, NULL, NULL)
        """,
        id,
        userId,
        cipher.encrypt(title),
        bodyRegion,
        openedOn);
    return id;
  }

  private UUID insertEntry(
      UUID userId,
      LocalDate occurredOn,
      String bodyRegion,
      short severity,
      String description,
      UUID issueId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO symptom_entries (
            id, user_id, occurred_on, body_region, severity,
            description_encrypted, issue_id, related_session_id, related_exercise_id,
            custom_exercise_name_encrypted, deleted_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, NULL, NULL, NULL, NULL)
        """,
        id,
        userId,
        occurredOn,
        bodyRegion,
        severity,
        cipher.encrypt(description),
        issueId);
    return id;
  }
}
