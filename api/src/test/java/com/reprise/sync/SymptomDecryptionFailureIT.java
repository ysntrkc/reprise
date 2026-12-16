package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.fixture.CapturedLog;
import com.reprise.security.JwtService;
import com.reprise.security.crypto.FieldCipher;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.user.Role;

import ch.qos.logback.classic.Level;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class SymptomDecryptionFailureIT extends AbstractIntegrationTest {

  private static final String PRIVATE_TEXT = "private knee description";
  private static final Instant OLD = Instant.parse("2026-09-20T09:00:00Z");

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private FieldCipher cipher;
  @Autowired private ObjectMapper mapper;

  private UUID user;
  private String email;

  @BeforeEach
  void createUser() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    user = fixture.user().id();
    email = "fixture-" + user + "@example.com";
  }

  @AfterEach
  void clearRows() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @ParameterizedTest
  @EnumSource(
      value = SyncEntityType.class,
      names = {"SYMPTOM_ENTRY", "SYMPTOM_ISSUE"})
  void should_failWholePullAndNameBadId_when_aMixedPageContainsCorruptCiphertext(
      SyncEntityType type) throws Exception {
    // Given: a good row precedes one corrupted row in the same page.
    UUID good = seed(type, OLD);
    UUID bad = seed(type, OLD.plusSeconds(1));
    corrupt(type, bad);

    // When
    String body;
    try (CapturedLog log = CapturedLog.raisingToDebug()) {
      body =
          mockMvc
              .perform(
                  get("/api/v1/sync/pull")
                      .header("Authorization", bearer())
                      .param("types", type.name())
                      .param("limit", "20"))
              .andExpect(status().isInternalServerError())
              .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
              .andReturn()
              .getResponse()
              .getContentAsString();

      // Then: the operator can identify the row; no encrypted or plaintext field is logged.
      assertThat(log.events())
          .anySatisfy(
              event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getLoggerName())
                    .isEqualTo("com.reprise.symptom.SymptomFeedLoader");
                assertThat(event.getFormattedMessage()).contains(type.name(), bad.toString());
              });
    }
    assertThat(body).doesNotContain(PRIVATE_TEXT, "description_encrypted", "title_encrypted");
    assertThat(body).doesNotContain(good.toString());
    assertThat(body).doesNotContain("nextCursor");
  }

  @ParameterizedTest
  @EnumSource(
      value = SyncEntityType.class,
      names = {"SYMPTOM_ENTRY", "SYMPTOM_ISSUE"})
  void should_failPushInsteadOfRetryingSilently_when_conflictWouldLoadCorruptCopy(
      SyncEntityType type) throws Exception {
    // Given: the client claims the id is new, but its existing server copy cannot decrypt.
    UUID bad = seed(type, OLD);
    corrupt(type, bad);
    MutationRequest mutation =
        new MutationRequest(
            type,
            SyncOperation.UPSERT,
            bad,
            null,
            OLD,
            mapper.valueToTree(
                type == SyncEntityType.SYMPTOM_ISSUE
                    ? Map.of("title", "Knee rehab", "openedOn", "2026-09-20")
                    : Map.of(
                        "occurredOn", "2026-09-20",
                        "bodyRegion", "KNEE_LEFT",
                        "severity", 4)),
            null);

    // When
    String body =
        mockMvc
            .perform(
                post("/api/v1/sync/push")
                    .header("Authorization", bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            new PushRequest(UuidV7.generate(), List.of(mutation)))))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    // Then
    assertThat(body).doesNotContain(PRIVATE_TEXT, "APPLY_FAILED", "serverPayload");
  }

  private UUID seed(SyncEntityType type, Instant stamped) {
    UUID id = UuidV7.generate();
    if (type == SyncEntityType.SYMPTOM_ISSUE) {
      jdbc.update(
          """
          INSERT INTO symptom_issues
            (id, user_id, title_encrypted, opened_on, updated_at)
          VALUES (?, ?, ?, ?, ?)
          """,
          id,
          user,
          cipher.encrypt(PRIVATE_TEXT),
          LocalDate.of(2026, 9, 20),
          Timestamp.from(stamped));
    } else {
      jdbc.update(
          """
          INSERT INTO symptom_entries
            (id, user_id, occurred_on, body_region, severity,
             description_encrypted, updated_at)
          VALUES (?, ?, ?, ?, ?, ?, ?)
          """,
          id,
          user,
          LocalDate.of(2026, 9, 20),
          "KNEE_LEFT",
          4,
          cipher.encrypt(PRIVATE_TEXT),
          Timestamp.from(stamped));
    }
    return id;
  }

  private void corrupt(SyncEntityType type, UUID id) {
    String table = type == SyncEntityType.SYMPTOM_ISSUE ? "symptom_issues" : "symptom_entries";
    String column =
        type == SyncEntityType.SYMPTOM_ISSUE ? "title_encrypted" : "description_encrypted";
    jdbc.update("UPDATE " + table + " SET " + column + " = ? WHERE id = ?", new byte[] {1, 1}, id);
  }

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, user, email, Role.USER);
  }
}
