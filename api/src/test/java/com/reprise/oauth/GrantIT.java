package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.security.JwtService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@Import(StubClientMetadata.class)
class GrantIT extends AbstractIntegrationTest {

  private static final String GRANTS = "/api/v1/oauth/grants";
  private static final String READ = "[\"sessions:read\"]";

  @Autowired private MockMvc mvc;
  @Autowired private ClientRegistry registry;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;

  private OAuthFlow flow;

  @BeforeEach
  @AfterEach
  void reset() {
    StubClientMetadata.reset();
    registry.clearCaches();
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    flow = new OAuthFlow(mvc, jdbc, jwtService, json);
  }

  @Test
  void should_listOnlyCallersLiveGrants_when_twoUsers() throws Exception {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();
    flow.tokens(a, "[\"sessions:read\",\"exercises:read\"]");
    flow.tokens(b, READ);
    flow.tokens(a, READ);
    jdbc.update(
        "update oauth_grants set revoked_at = now() where id = (select id from oauth_grants"
            + " where user_id = ? order by created_at limit 1)",
        a);
    flow.tokens(a, "[\"routines:read\"]");

    // When / Then
    mvc.perform(get(GRANTS).header("Authorization", "Bearer " + flow.jwt(a)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].scopes[0]").value("routines:read"))
        .andExpect(jsonPath("$[0].clientName").value("ChatGPT"))
        .andExpect(jsonPath("$[0].clientHost").isNotEmpty())
        .andExpect(jsonPath("$[1].scopes[0]").value("sessions:read"));
  }

  @Test
  void should_omitGrant_when_itsRefreshTokenHasLapsed() throws Exception {
    // Given
    UUID user = fixture.user().id();
    flow.tokens(user, READ);
    mvc.perform(get(GRANTS).header("Authorization", "Bearer " + flow.jwt(user)))
        .andExpect(jsonPath("$.length()").value(1));

    // When
    jdbc.update(
        "update oauth_tokens set expires_at = now() - interval '1 second' where kind = 'REFRESH'");

    // Then
    mvc.perform(get(GRANTS).header("Authorization", "Bearer " + flow.jwt(user)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(0));
  }

  @Test
  void should_revoke_when_ownerDeletes() throws Exception {
    // Given
    UUID user = fixture.user().id();
    JsonNode tokens = flow.tokens(user, READ);
    UUID id = jdbc.queryForObject("select id from oauth_grants", UUID.class);
    String access = tokens.get("access_token").asText();
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", "Bearer " + access))
        .andExpect(status().isOk());

    // When
    mvc.perform(delete(GRANTS + "/" + id).header("Authorization", "Bearer " + flow.jwt(user)))
        .andExpect(status().isNoContent());

    // Then
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", "Bearer " + access))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/v1/oauth/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "refresh_token")
                .param("client_id", StubClientMetadata.CHATGPT)
                .param("refresh_token", tokens.get("refresh_token").asText())
                .with(
                    r -> {
                      r.setRemoteAddr("10.7.0.1");
                      return r;
                    }))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_grant"));
    mvc.perform(delete(GRANTS + "/" + id).header("Authorization", "Bearer " + flow.jwt(user)))
        .andExpect(status().isNotFound());
    assertThat(jdbc.queryForObject("select count(*) from oauth_grants", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void should_answer404_when_otherUsersGrant() throws Exception {
    // Given
    UUID owner = fixture.user().id();
    UUID other = fixture.user().id();
    flow.tokens(owner, READ);
    UUID id = jdbc.queryForObject("select id from oauth_grants", UUID.class);

    // When / Then
    mvc.perform(delete(GRANTS + "/" + id).header("Authorization", "Bearer " + flow.jwt(other)))
        .andExpect(status().isNotFound());
    assertThat(jdbc.queryForObject("select revoked_at from oauth_grants", Object.class)).isNull();
  }

  @Test
  void should_refuse_when_calledWithOAuthToken() throws Exception {
    // Given
    String access = flow.tokens(fixture.user().id(), READ).get("access_token").asText();

    // When / Then
    mvc.perform(get(GRANTS).header("Authorization", "Bearer " + access))
        .andExpect(status().isForbidden());
  }

  @Test
  void should_answer401_when_anonymous() throws Exception {
    // When / Then
    mvc.perform(get(GRANTS)).andExpect(status().isUnauthorized());
  }
}
