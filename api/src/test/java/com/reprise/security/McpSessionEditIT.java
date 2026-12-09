package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/**
 * The REST behaviour the MCP session-edit tools rely on: {@code PATCH} and {@code DELETE} on {@code
 * /workout-sessions/{id}} with a personal API token holding {@code sessions:write}, the {@code
 * mcp-write-tools} switch on. The off-switch half lives in {@link McpWriteDisabledIT}.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.features.mcp-write-tools=true")
class McpSessionEditIT extends AbstractIntegrationTest {

  private static final String SESSIONS = "/api/v1/workout-sessions";

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;

  @BeforeEach
  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_patchOwnSession_when_tokenHoldsSessionsWrite() throws Exception {
    // Given: an owner's token and one of the owner's sessions
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID sessionId = createSession(token);
    int version = versionOf(sessionId);

    // When: the token patches the note with the current version
    mvc.perform(
            patch(SESSIONS + "/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"felt strong\"}"))
        // Then: 200 with the new note and the next version
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.note").value("felt strong"))
        .andExpect(jsonPath("$.version").value(version + 1));
    assertThat(noteOf(sessionId)).isEqualTo("felt strong");
    assertThat(versionOf(sessionId)).isEqualTo(version + 1);
  }

  @Test
  void should_answer404_when_patchingAnotherUsersSession() throws Exception {
    // Given: the owner's token, and a session that belongs to a second user
    UUID ownerId = fixture.user().id();
    UUID strangerId = fixture.user().id();
    String ownerToken = createToken(ownerId);
    UUID strangerSession = createSession(createToken(strangerId));
    int version = versionOf(strangerSession);

    // When: the owner's token patches the stranger's session
    mvc.perform(
            patch(SESSIONS + "/" + strangerSession)
                .header("Authorization", "Bearer " + ownerToken)
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"hijacked\"}"))
        // Then: 404, and the stranger's row is untouched
        .andExpect(status().isNotFound());
    assertThat(noteOf(strangerSession)).isNull();
    assertThat(versionOf(strangerSession)).isEqualTo(version);
  }

  @Test
  void should_answer409WithServerVersion_when_ifMatchIsStale() throws Exception {
    // Given: an owned session at some version
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID sessionId = createSession(token);
    int version = versionOf(sessionId);

    // When: the patch carries a version that is not current
    mvc.perform(
            patch(SESSIONS + "/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version + 5)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"stale\"}"))
        // Then: 409 VERSION_CONFLICT naming the server's version, and nothing changed
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(version));
    assertThat(noteOf(sessionId)).isNull();
    assertThat(versionOf(sessionId)).isEqualTo(version);
  }

  @Test
  void should_leaveStatusAlone_when_patchSendsStatus() throws Exception {
    // Given: a COMPLETED session (PatchSessionRequest has no status field)
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID sessionId = createSession(token);
    int version = versionOf(sessionId);

    // When: a patch sends status DRAFT alongside a note
    mvc.perform(
            patch(SESSIONS + "/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"DRAFT\",\"note\":\"ignore status\"}"))
        // Then: the unknown field is ignored, the note applies, the status stays COMPLETED
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("COMPLETED"));
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("COMPLETED");
    assertThat(noteOf(sessionId)).isEqualTo("ignore status");
  }

  @Test
  void should_tombstoneOwnSession_when_deleting() throws Exception {
    // Given: an owned session with one exercise and one set
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID sessionId = createSession(token);
    int version = versionOf(sessionId);

    // When: the token deletes it with the current version
    mvc.perform(
            delete(SESSIONS + "/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version))
        // Then: 204, and the session, its exercise and its set are all tombstoned
        .andExpect(status().isNoContent());
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM workout_sessions WHERE id = ?",
                Boolean.class,
                sessionId))
        .isTrue();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE session_id = ? AND deleted_at IS NULL",
                Integer.class,
                sessionId))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM exercise_sets s JOIN session_exercises e"
                    + " ON s.session_exercise_id = e.id"
                    + " WHERE e.session_id = ? AND s.deleted_at IS NULL",
                Integer.class,
                sessionId))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM exercise_sets s JOIN session_exercises e"
                    + " ON s.session_exercise_id = e.id WHERE e.session_id = ?",
                Integer.class,
                sessionId))
        .isOne();
  }

  @Test
  void should_answer404_when_deletingAnotherUsersSession() throws Exception {
    // Given: the owner's token, and a session that belongs to a second user
    UUID ownerId = fixture.user().id();
    UUID strangerId = fixture.user().id();
    String ownerToken = createToken(ownerId);
    UUID strangerSession = createSession(createToken(strangerId));
    int version = versionOf(strangerSession);

    // When: the owner's token deletes the stranger's session
    mvc.perform(
            delete(SESSIONS + "/" + strangerSession)
                .header("Authorization", "Bearer " + ownerToken)
                .header("If-Match", version))
        // Then: 404, and nothing of the stranger's is tombstoned
        .andExpect(status().isNotFound());
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM workout_sessions WHERE id = ?",
                Boolean.class,
                strangerSession))
        .isTrue();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE session_id = ? AND deleted_at IS NULL",
                Integer.class,
                strangerSession))
        .isOne();
    assertThat(versionOf(strangerSession)).isEqualTo(version);
  }

  @Test
  void should_answer409_when_deleteIfMatchIsStale() throws Exception {
    // Given: an owned session at some version
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID sessionId = createSession(token);
    int version = versionOf(sessionId);

    // When: the delete carries a version that is not current
    mvc.perform(
            delete(SESSIONS + "/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version + 5))
        // Then: 409 VERSION_CONFLICT, and the session is not tombstoned
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(version));
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM workout_sessions WHERE id = ?",
                Boolean.class,
                sessionId))
        .isTrue();
  }

  private int versionOf(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
  }

  private String noteOf(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT note FROM workout_sessions WHERE id = ?", String.class, sessionId);
  }

  private String jwt(UUID userId) {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    return AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }

  private String createToken(UUID userId) throws Exception {
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt(userId))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"name\":\"MCP editor\",\"scopes\":[\"sessions:read\",\"sessions:write\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    return json.readTree(created.getResponse().getContentAsString()).get("token").asText();
  }

  private UUID createSession(String token) throws Exception {
    UUID sessionId = UuidV7.generate();
    mvc.perform(
            post(SESSIONS)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    ("{\"id\":\"%s\",\"performedOn\":\"2026-08-15\",\"status\":\"COMPLETED\","
                            + "\"completedAt\":\"2026-08-15T10:00:00Z\",\"exercises\":[{\"id\":\"%s\","
                            + "\"customName\":\"Sled Push\",\"orderIndex\":0,\"kind\":\"STRENGTH\","
                            + "\"sets\":[{\"id\":\"%s\",\"setIndex\":0,\"setType\":\"WORKING\","
                            + "\"reps\":10}]}]}")
                        .formatted(sessionId, UuidV7.generate(), UuidV7.generate())))
        .andExpect(status().isCreated());
    return sessionId;
  }
}
