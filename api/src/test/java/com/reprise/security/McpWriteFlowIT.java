package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
 * The sub-project 21 write path through real API tokens: a token minted over HTTP with a JWT, held
 * scope, the {@code mcp-write-tools} switch on. The off-switch lives in {@link McpWriteDisabledIT},
 * because a {@code @TestPropertySource} cannot be toggled per test.
 *
 * <p>{@code GET /places} with and without {@code places:read} is already proven by {@link
 * ApiTokenRouteRequestIT}, which runs every scope row, and is not repeated here.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.features.mcp-write-tools=true")
class McpWriteFlowIT extends AbstractIntegrationTest {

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
  void should_createOwnedSession_when_tokenHoldsSessionsWriteScope() throws Exception {
    // given: a real sessions:write token for one user, and a second user
    UUID ownerId = fixture.user().id();
    UUID strangerId = fixture.user().id();
    String token = createToken(ownerId, "sessions:write");
    UUID sessionId = UuidV7.generate();

    // when: the token posts a client-identified completed session
    mvc.perform(
            post(SESSIONS)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(sessionBody(sessionId)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(sessionId.toString()))
        .andExpect(jsonPath("$.status").value("COMPLETED"));

    // then: the row is the owner's, and the owner's JWT reads it back
    assertThat(
            jdbc.queryForObject(
                "SELECT user_id FROM workout_sessions WHERE id = ?", UUID.class, sessionId))
        .isEqualTo(ownerId);
    mvc.perform(get(SESSIONS + "/" + sessionId).header("Authorization", "Bearer " + jwt(ownerId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].customName").value("Sled Push"));

    // and: a second user's JWT gets 404, not the row
    mvc.perform(
            get(SESSIONS + "/" + sessionId).header("Authorization", "Bearer " + jwt(strangerId)))
        .andExpect(status().isNotFound());
  }

  @Test
  void should_answerDuplicateResource_when_sameSessionIdIsPostedTwice() throws Exception {
    // given: a token that already created a session
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId, "sessions:write");
    UUID sessionId = UuidV7.generate();
    mvc.perform(
            post(SESSIONS)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(sessionBody(sessionId)))
        .andExpect(status().isCreated());

    // when: the same id is posted again
    mvc.perform(
            post(SESSIONS)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(sessionBody(sessionId)))
        // then: 409 DUPLICATE_RESOURCE, and still exactly one row
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isOne();
  }

  @Test
  void should_refuseSessionWrite_when_tokenLacksSessionsWriteScope() throws Exception {
    // given: a real token holding only sessions:read
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId, "sessions:read");
    UUID sessionId = UuidV7.generate();

    // when / then: the write is refused for scope, and nothing is written
    mvc.perform(
            post(SESSIONS)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(sessionBody(sessionId)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isZero();
  }

  private String jwt(UUID userId) {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    return AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }

  private String createToken(UUID userId, String scope) throws Exception {
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt(userId))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"MCP writer\",\"scopes\":[\"" + scope + "\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    return json.readTree(created.getResponse().getContentAsString()).get("token").asText();
  }

  private static String sessionBody(UUID sessionId) {
    return ("{\"id\":\"%s\",\"performedOn\":\"2026-08-15\",\"status\":\"COMPLETED\","
            + "\"completedAt\":\"2026-08-15T10:00:00Z\",\"exercises\":[{\"id\":\"%s\","
            + "\"customName\":\"Sled Push\",\"orderIndex\":0,\"kind\":\"STRENGTH\","
            + "\"sets\":[{\"id\":\"%s\",\"setIndex\":0,\"setType\":\"WORKING\",\"reps\":10}]}]}")
        .formatted(sessionId, UuidV7.generate(), UuidV7.generate());
  }
}
