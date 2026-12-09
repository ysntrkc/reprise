package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/**
 * The default-off half of {@link McpWriteFlowIT}: no {@code app.features.mcp-write-tools} property
 * is set, so this class runs against the shipped default (false).
 */
@AutoConfigureMockMvc
class McpWriteDisabledIT extends AbstractIntegrationTest {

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
  void should_refuseSessionWrite_when_scopeIsHeldButSwitchIsOff() throws Exception {
    // given: a real sessions:write token, minted over HTTP with the owner's JWT
    UUID userId = fixture.user().id();
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    String jwt = AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"MCP writer\",\"scopes\":[\"sessions:write\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    String token = json.readTree(created.getResponse().getContentAsString()).get("token").asText();
    UUID sessionId = UuidV7.generate();

    // when: the token tries to create a session
    mvc.perform(
            post("/api/v1/workout-sessions")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"%s\",\"performedOn\":\"2026-08-15\"}".formatted(sessionId)))
        // then: refused as FEATURE_DISABLED, and no row exists
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isZero();
  }

  @Test
  void should_refusePatch_when_switchIsOff() throws Exception {
    // Given: a sessions:write token and an existing session of the owner
    UUID userId = fixture.user().id();
    String token = createSessionsWriteToken(userId);
    UUID sessionId = fixture.session(userId, java.time.LocalDate.parse("2026-08-15")).id();

    // When: the token patches the session
    mvc.perform(
            patch("/api/v1/workout-sessions/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", 1)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"nope\"}"))
        // Then: refused as FEATURE_DISABLED, and the row is unchanged
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
    assertThat(
            jdbc.queryForObject(
                "SELECT note FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isNull();
  }

  @Test
  void should_refuseSessionPut_when_switchIsOff() throws Exception {
    // Given: a sessions:write token and an existing session of the owner
    UUID userId = fixture.user().id();
    String token = createSessionsWriteToken(userId);
    UUID sessionId = fixture.session(userId, java.time.LocalDate.parse("2026-08-15")).id();

    // When: the token replaces the session
    mvc.perform(
            put("/api/v1/workout-sessions/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", 1)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-08-16\",\"exercises\":[]}"))
        // Then: refused as FEATURE_DISABLED, and the row is unchanged
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
    assertThat(
            jdbc.queryForObject(
                "SELECT performed_on FROM workout_sessions WHERE id = ?",
                java.time.LocalDate.class,
                sessionId))
        .isEqualTo(java.time.LocalDate.parse("2026-08-15"));
  }

  @Test
  void should_refuseDelete_when_switchIsOff() throws Exception {
    // Given: a sessions:write token and an existing session of the owner
    UUID userId = fixture.user().id();
    String token = createSessionsWriteToken(userId);
    UUID sessionId = fixture.session(userId, java.time.LocalDate.parse("2026-08-15")).id();

    // When: the token deletes the session
    mvc.perform(
            delete("/api/v1/workout-sessions/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", 1))
        // Then: refused as FEATURE_DISABLED, and the session is not tombstoned
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM workout_sessions WHERE id = ?",
                Boolean.class,
                sessionId))
        .isTrue();
  }

  @Test
  void should_refuseRoutinePut_when_switchIsOff() throws Exception {
    // Given: a routine of the owner and a routines:write token
    UUID userId = fixture.user().id();
    String token = createRoutinesWriteToken(userId);
    UUID routineId = fixture.routine(userId, "Original");

    // When: the token puts to the routine
    mvc.perform(
            put("/api/v1/routines/" + routineId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", 0)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Changed\",\"exercises\":[]}"))
        // Then: refused as FEATURE_DISABLED, and the name is unchanged
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
    assertThat(
            jdbc.queryForObject("SELECT name FROM routines WHERE id = ?", String.class, routineId))
        .isEqualTo("Original");
  }

  @Test
  void should_refuseFromSessionEvenAsADryRun_when_switchIsOff() throws Exception {
    // Given: a session of the owner and a routines:write token
    UUID userId = fixture.user().id();
    String token = createRoutinesWriteToken(userId);
    UUID sessionId = fixture.session(userId, java.time.LocalDate.parse("2026-08-15")).id();

    // When: the token asks for a dry-run draft
    mvc.perform(
            post("/api/v1/routines/from-session/" + sessionId + "?dryRun=true")
                .header("Authorization", "Bearer " + token))
        // Then: refused as FEATURE_DISABLED before the controller (a write-scoped route)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
  }

  private String createRoutinesWriteToken(UUID userId) throws Exception {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    String jwt = AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"name\":\"MCP routines\",\"scopes\":[\"routines:read\",\"routines:write\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    return json.readTree(created.getResponse().getContentAsString()).get("token").asText();
  }

  private String createSessionsWriteToken(UUID userId) throws Exception {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    String jwt = AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"MCP writer\",\"scopes\":[\"sessions:write\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    return json.readTree(created.getResponse().getContentAsString()).get("token").asText();
  }

  @Test
  void should_refuseSymptomLog_when_switchIsOff() throws Exception {
    // Given: a symptoms:write token
    UUID userId = fixture.user().id();
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    String jwt = AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"Diary\",\"scopes\":[\"symptoms:write\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    String token = json.readTree(created.getResponse().getContentAsString()).get("token").asText();
    UUID id = UuidV7.generate();

    // When
    mvc.perform(
            post("/api/v1/symptoms")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"%s\",\"occurredOn\":\"2020-03-01\",\"bodyRegion\":\"KNEE_LEFT\",\"severity\":4}"
                        .formatted(id)))
        // Then: refused as FEATURE_DISABLED, and no row exists
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM symptom_entries WHERE id = ?", Integer.class, id))
        .isZero();
  }
}
