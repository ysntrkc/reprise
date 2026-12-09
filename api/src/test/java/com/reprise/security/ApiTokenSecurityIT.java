package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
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
import com.reprise.fixture.AccessTokens;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class ApiTokenSecurityIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;
  @Autowired private Clock clock;

  @BeforeEach
  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_allowOnlyHeldReadScope_when_tokenCallsApi() throws Exception {
    Token token = createToken(Role.USER, "exercises:read");
    mvc.perform(get("/api/v1/exercises").header("Authorization", bearer(token.raw())))
        .andExpect(status().isOk());
    mvc.perform(
            get("/reprise/api/v1/exercises")
                .contextPath("/reprise")
                .header("Authorization", bearer(token.raw())))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/routines").header("Authorization", bearer(token.raw())))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  @Test
  void should_denyEveryForbiddenFamily_beforePublicAndRoleRules() throws Exception {
    Token token = createToken(Role.ADMIN, "exercises:read");
    for (String path :
        new String[] {
          "/api/v1/sync/pull", "/api/v1/sync/pull/", "/api/v1/auth/login",
          "/api/v1/api-tokens", "/api/v1/places", "/api/v1/invites"
        }) {
      mvc.perform(get(path).header("Authorization", bearer(token.raw())))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
    }
  }

  @Test
  void should_answerCurrentTokenOnly_when_apiTokensFamilyIsOtherwiseDenied() throws Exception {
    Token token = createToken(Role.ADMIN, "exercises:read");
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", bearer(token.raw())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(token.id().toString()));
    mvc.perform(get("/api/v1/api-tokens").header("Authorization", bearer(token.raw())))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
    mvc.perform(delete("/api/v1/api-tokens/current").header("Authorization", bearer(token.raw())))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  @Test
  void should_disableTokenWritesByDefault_when_scopeIsHeld() throws Exception {
    Token token = createToken(Role.USER, "exercises:write");
    mvc.perform(
            post("/api/v1/exercises")
                .header("Authorization", bearer(token.raw()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Token Exercise\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
  }

  @Test
  void should_answerLikeBadJwt_when_tokenIsUnknownRevokedOrExpired() throws Exception {
    Token revoked = createToken(Role.USER, "exercises:read");
    Token expired = createToken(Role.USER, "exercises:read");
    mvc.perform(
            delete("/api/v1/api-tokens/" + revoked.id())
                .header("Authorization", bearer(revoked.jwt())))
        .andExpect(status().isNoContent());
    jdbc.update(
        "UPDATE api_tokens SET expires_at = ? WHERE id = ?",
        Timestamp.from(clock.instant().minusSeconds(1)),
        expired.id());
    JsonNode badJwt = rejection("not.a.jwt");
    for (String raw : new String[] {"rpr_live_unknown", revoked.raw(), expired.raw()}) {
      JsonNode result = rejection(raw);
      assertThat(result.get("status").asInt()).isEqualTo(badJwt.get("status").asInt());
      assertThat(result.get("title").asText()).isEqualTo(badJwt.get("title").asText());
      assertThat(result.get("code").asText()).isEqualTo(badJwt.get("code").asText());
    }
  }

  private JsonNode rejection(String raw) throws Exception {
    var result =
        mvc.perform(get("/api/v1/exercises").header("Authorization", bearer(raw)))
            .andExpect(status().isUnauthorized())
            .andReturn();
    return json.readTree(result.getResponse().getContentAsString());
  }

  private Token createToken(Role role, String scope) throws Exception {
    UUID userId = fixture.user().id();
    if (role == Role.ADMIN) {
      jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", userId);
    }
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    String jwt = AccessTokens.forStoredUser(jdbc, jwtService, userId, email, role);
    var result =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", bearer(jwt))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"Security test\",\"scopes\":[\"" + scope + "\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    JsonNode body = json.readTree(result.getResponse().getContentAsString());
    return new Token(UUID.fromString(body.get("id").asText()), body.get("token").asText(), jwt);
  }

  private static String bearer(String raw) {
    return "Bearer " + raw;
  }

  private record Token(UUID id, String raw, String jwt) {}
}
