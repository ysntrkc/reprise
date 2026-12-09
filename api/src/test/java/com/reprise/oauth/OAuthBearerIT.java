package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.notification.EmailSender;
import com.reprise.security.JwtService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@Import(StubClientMetadata.class)
class OAuthBearerIT extends AbstractIntegrationTest {

  private static final String SESSIONS = "/api/v1/workout-sessions";
  private static final String READ = "[\"sessions:read\"]";

  @Autowired private MockMvc mvc;
  @Autowired private ClientRegistry registry;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;
  @Autowired private OAuthGrantRevoker revoker;
  @Autowired private PasswordEncoder passwordEncoder;
  @MockitoBean private EmailSender emailSender;

  private OAuthFlow flow;

  @BeforeEach
  @AfterEach
  void reset() {
    StubClientMetadata.reset();
    registry.clearCaches();
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    flow = new OAuthFlow(mvc, jdbc, jwtService, json);
  }

  private ResultActions call(String path, String token) throws Exception {
    MockHttpServletRequestBuilder request = get(path).header("Authorization", "Bearer " + token);
    return mvc.perform(request);
  }

  private String access(UUID userId, String scopes) throws Exception {
    return flow.tokens(userId, scopes).get("access_token").asText();
  }

  @Test
  void should_callRestWithinGrantedScopes_when_bearerIsOAuthAccessToken() throws Exception {
    // Given
    String token = access(fixture.user().id(), READ);

    // When / Then
    call(SESSIONS, token).andExpect(status().isOk());
    mvc.perform(
            post(SESSIONS)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.not("FEATURE_DISABLED")));
  }

  @Test
  void should_refuseTokenManagementAndOAuthRoutes_when_bearerIsOAuthAccessToken() throws Exception {
    // Given
    String token = access(fixture.user().id(), READ);

    // When / Then
    mvc.perform(
            post("/api/v1/api-tokens")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\",\"scopes\":[\"sessions:read\"]}"))
        .andExpect(status().isForbidden());
    call("/api/v1/oauth/requests/x", token).andExpect(status().isForbidden());
  }

  @Test
  void should_refuseWrite_when_writeScopeGrantedButSwitchOff() throws Exception {
    // Given
    String token = access(fixture.user().id(), "[\"sessions:write\"]");

    // When / Then
    mvc.perform(
            post(SESSIONS)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"%s\",\"performedOn\":\"2026-08-15\"}".formatted(UUID.randomUUID())))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
  }

  @Test
  void should_describeOAuthToken_when_currentRequested() throws Exception {
    // Given
    JsonNode tokens = flow.tokens(fixture.user().id(), "[\"sessions:read\",\"exercises:read\"]");
    String raw = tokens.get("access_token").asText();
    UUID grantId = jdbc.queryForObject("select id from oauth_grants", UUID.class);
    Instant expires =
        jdbc.queryForObject(
                "select expires_at from oauth_tokens where kind = 'ACCESS'",
                java.sql.Timestamp.class)
            .toInstant();

    // When / Then
    call("/api/v1/api-tokens/current", raw)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.writeToolsEnabled").value(false))
        .andExpect(jsonPath("$.id").value(grantId.toString()))
        .andExpect(jsonPath("$.name").value("ChatGPT"))
        .andExpect(jsonPath("$.tokenPrefix").value("rpr_oat_" + raw.substring(8, 16) + "\u2026"))
        .andExpect(jsonPath("$.scopes[0]").value("exercises:read"))
        .andExpect(jsonPath("$.scopes[1]").value("sessions:read"))
        .andExpect(jsonPath("$.expiresAt").value(expires.toString()));
  }

  @Test
  void should_answer401_when_grantRevoked() throws Exception {
    // Given
    String token = access(fixture.user().id(), READ);
    jdbc.update("update oauth_grants set revoked_at = now()");

    // When / Then
    call(SESSIONS, token).andExpect(status().isUnauthorized());
  }

  @Test
  void should_answer401_when_accessExpired() throws Exception {
    // Given
    String token = access(fixture.user().id(), READ);
    jdbc.update(
        "update oauth_tokens set expires_at = now() - interval '1 minute' where kind = 'ACCESS'");

    // When / Then
    call(SESSIONS, token).andExpect(status().isUnauthorized());
  }

  @Test
  void should_answer401_when_resourceMismatch() throws Exception {
    // Given
    String token = access(fixture.user().id(), READ);
    jdbc.update("update oauth_grants set resource = 'https://other.example/mcp'");

    // When / Then
    call(SESSIONS, token).andExpect(status().isUnauthorized());
  }

  @Test
  void should_answer401_when_refreshTokenUsedAsBearer() throws Exception {
    // Given
    String refresh = flow.tokens(fixture.user().id(), READ).get("refresh_token").asText();

    // When / Then
    call(SESSIONS, refresh).andExpect(status().isUnauthorized());
  }

  @Test
  void should_keepOldAccessToken_when_refreshed() throws Exception {
    // Given
    JsonNode first = flow.tokens(fixture.user().id(), READ);
    mvc.perform(
            post("/api/v1/oauth/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "refresh_token")
                .param("client_id", StubClientMetadata.CHATGPT)
                .param("refresh_token", first.get("refresh_token").asText())
                .with(
                    r -> {
                      r.setRemoteAddr("10.3.0.1");
                      return r;
                    }))
        .andExpect(status().isOk());

    // When / Then
    call(SESSIONS, first.get("access_token").asText()).andExpect(status().isOk());
  }

  @Test
  void should_isolateUsers_when_twoUsersHoldGrants() throws Exception {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    UUID sessionA = fixture.session(a, LocalDate.of(2026, 8, 1)).id();
    UUID sessionB = fixture.session(b, LocalDate.of(2026, 8, 2)).id();
    String tokenB = access(b, READ);

    // When / Then
    call(SESSIONS + "/" + sessionB, tokenB).andExpect(status().isOk());
    call(SESSIONS + "/" + sessionA, tokenB).andExpect(status().isNotFound());
    call(SESSIONS, tokenB)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(sessionB.toString()));
  }

  @Test
  void should_answer401_when_passwordResetRevokedGrants() throws Exception {
    // Given
    UUID user = fixture.user().id();
    String token = access(user, READ);

    // When
    revoker.revokeAll(user);

    // Then
    call(SESSIONS, token).andExpect(status().isUnauthorized());
  }

  @Test
  void should_answer401_when_accountDeletionWasRequested() throws Exception {
    // Given
    UUID user = fixture.user().id();
    jdbc.update(
        "update users set password_hash = ? where id = ?",
        passwordEncoder.encode("pw-delete"),
        user);
    String token = access(user, READ);
    call(SESSIONS, token).andExpect(status().isOk());

    // When
    mvc.perform(
            post("/api/v1/account/deletion")
                .header("Authorization", "Bearer " + flow.jwt(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"pw-delete\"}"))
        .andExpect(status().isOk());

    // Then
    call(SESSIONS, token).andExpect(status().isUnauthorized());
  }

  @Test
  void should_touchLastUsed_when_used() throws Exception {
    // Given
    String token = access(fixture.user().id(), READ);
    assertThat(jdbc.queryForObject("select last_used_at from oauth_grants", Object.class)).isNull();

    // When
    call(SESSIONS, token).andExpect(status().isOk());

    // Then
    assertThat(jdbc.queryForObject("select last_used_at from oauth_grants", Object.class))
        .isNotNull();
  }
}
