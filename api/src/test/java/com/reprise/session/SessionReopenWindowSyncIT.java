package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * BR-03 on the sync push endpoint ({@code POST /api/v1/sync/push}) against real PostgreSQL.
 *
 * <p>Deliberately not {@code @Transactional}: the push's {@code MutationApplier} runs each mutation
 * in {@code REQUIRES_NEW}, which commits on its own, so cleanup is an explicit {@code TRUNCATE} in
 * {@code @BeforeEach} and {@code @AfterEach}.
 */
@AutoConfigureMockMvc
class SessionReopenWindowSyncIT extends AbstractIntegrationTest {

  private static final String PUSH = "/api/v1/sync/push";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private Clock clock;
  @Autowired private ObjectMapper objectMapper;

  @BeforeEach
  void emptyTheSystemBefore() {
    emptyTheSystem();
  }

  @AfterEach
  void emptyTheSystemAfter() {
    emptyTheSystem();
  }

  private void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_answerReopenWindowClosed_when_aPushReopensAnOldSessionWithoutAClaim()
      throws Exception {
    // given: completed 72h ago, updated 71h ago
    UUID user = insertUser(uniqueEmail("reopen-window-closed"));
    Instant now = clock.instant();
    Instant completedAt = now.minus(Duration.ofHours(72));
    Instant updatedAt = now.minus(Duration.ofHours(71));
    UUID sessionId = insertSession(user, completedAt, updatedAt);

    // when: pushed with status DRAFT, baseVersion 0, omitting reopenedAt
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-12");
    payload.put("status", "DRAFT");
    payload.putArray("exercises");

    Instant clientUpdatedAt = now.minus(Duration.ofMinutes(1));
    ObjectNode mutation = upsertMutation(sessionId, 0, clientUpdatedAt, payload);

    // then: REOPEN_WINDOW_CLOSED with server copy, applied empty, row untouched
    push(user, mutation)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isEmpty())
        .andExpect(jsonPath("$.conflicts[0].reason").value("REOPEN_WINDOW_CLOSED"))
        .andExpect(jsonPath("$.conflicts[0].serverVersion").value(0))
        .andExpect(jsonPath("$.conflicts[0].serverPayload.status").value("COMPLETED"));

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("COMPLETED");
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isZero();
  }

  @Test
  void should_applyTheReopen_when_theClientReopenedInsideTheWindow() throws Exception {
    // given: completed 72h ago, updated 70h ago
    UUID user = insertUser(uniqueEmail("reopen-inside-window"));
    Instant now = clock.instant();
    Instant completedAt = now.minus(Duration.ofHours(72));
    Instant updatedAt = now.minus(Duration.ofHours(70));
    UUID sessionId = insertSession(user, completedAt, updatedAt);

    // when: payload adds reopenedAt = now - 30h (within 48h of completedAt)
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-12");
    payload.put("status", "DRAFT");
    payload.put("reopenedAt", now.minus(Duration.ofHours(30)).toString());
    payload.putArray("exercises");

    Instant clientUpdatedAt = now.minus(Duration.ofMinutes(1));
    ObjectNode mutation = upsertMutation(sessionId, 0, clientUpdatedAt, payload);

    // then: applied, row becomes DRAFT with completed_at IS NULL
    push(user, mutation)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied[0]").value(sessionId.toString()))
        .andExpect(jsonPath("$.conflicts").isEmpty());

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("DRAFT");
    assertThat(
            jdbc.queryForObject(
                "SELECT completed_at FROM workout_sessions WHERE id = ?",
                Timestamp.class,
                sessionId))
        .isNull();
  }

  @Test
  void should_applyAContentEditLeftCompleted_when_theServerCompletedAtIsEchoedInMilliseconds()
      throws Exception {
    // given: server completedAt has six fractional digits (.123456Z)
    UUID user = insertUser(uniqueEmail("edit-left-completed"));
    Instant now = clock.instant();
    Instant base = now.minus(Duration.ofHours(72)).truncatedTo(ChronoUnit.SECONDS);
    Instant completedAt = Instant.parse(base.toString().replace("Z", ".123456Z"));
    Instant updatedAt = now.minus(Duration.ofHours(72));
    UUID sessionId = insertSession(user, completedAt, updatedAt);

    // when: payload echoes completedAt in milliseconds (.123Z) and leaves status COMPLETED
    String echoedCompletedAt = base.toString().replace("Z", ".123Z");
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", "2026-08-12");
    payload.put("status", "COMPLETED");
    payload.put("completedAt", echoedCompletedAt);
    payload.put("note", "left completed");
    payload.putArray("exercises");

    Instant clientUpdatedAt = now.minus(Duration.ofMinutes(1));
    ObjectNode mutation = upsertMutation(sessionId, 0, clientUpdatedAt, payload);

    // then: applied, row still COMPLETED with updated note and bumped version
    push(user, mutation)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied[0]").value(sessionId.toString()))
        .andExpect(jsonPath("$.conflicts").isEmpty());

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("COMPLETED");
    assertThat(
            jdbc.queryForObject(
                "SELECT note FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("left completed");
    // A replace changing a session field bumps version twice (forced lock increment + field
    // UPDATE); see SessionReplaceIT#should_moveTheVersionByTwo_when_aSessionFieldChangedAsWell
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isEqualTo(2);
  }

  // ------------------------------------------------------------------------------- fixtures

  private ResultActions push(UUID userId, ObjectNode... mutations) throws Exception {
    ObjectNode body = objectMapper.createObjectNode();
    body.put("clientId", UuidV7.generate().toString());
    ArrayNode array = body.putArray("mutations");
    for (ObjectNode mutation : mutations) {
      array.add(mutation);
    }
    return mockMvc.perform(
        post(PUSH)
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body))
            .with(authentication(token(userId))));
  }

  private ObjectNode upsertMutation(
      UUID entityId, Integer baseVersion, Instant clientUpdatedAt, ObjectNode payload) {
    ObjectNode mutation = objectMapper.createObjectNode();
    mutation.put("entityType", "WORKOUT_SESSION");
    mutation.put("operation", "UPSERT");
    mutation.put("entityId", entityId.toString());
    if (baseVersion == null) {
      mutation.putNull("baseVersion");
    } else {
      mutation.put("baseVersion", baseVersion);
    }
    mutation.put("clientUpdatedAt", clientUpdatedAt.toString());
    mutation.set("payload", payload);
    return mutation;
  }

  private UUID insertSession(UUID userId, Instant completedAt, Instant updatedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, version, completed_at, updated_at) "
            + "VALUES (?, ?, ?, 'COMPLETED', 0, ?, ?)",
        id,
        userId,
        LocalDate.of(2026, 8, 12),
        Timestamp.from(completedAt),
        Timestamp.from(updatedAt));
    return id;
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Sync Probe");
    return id;
  }

  private UsernamePasswordAuthenticationToken token(UUID userId) {
    return new UsernamePasswordAuthenticationToken(
        new CurrentUser(userId, "sync-reopen-" + userId + "@example.com", Role.USER),
        null,
        List.of());
  }
}
