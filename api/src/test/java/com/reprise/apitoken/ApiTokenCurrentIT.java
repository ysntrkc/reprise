package com.reprise.apitoken;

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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class ApiTokenCurrentIT extends AbstractIntegrationTest {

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
  void should_describeTheCallingToken_when_ownerHoldsTwoTokens() throws Exception {
    // Given: two real tokens for one owner
    String jwt = jwt();
    Created first = create(jwt, "First", "\"sessions:read\",\"exercises:read\"");
    Created second = create(jwt, "Second", "\"analytics:read\"");

    // When / Then: each bearer sees its own metadata, scopes sorted by wire name
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", "Bearer " + first.raw))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.writeToolsEnabled").value(false))
        .andExpect(jsonPath("$.id").value(first.id.toString()))
        .andExpect(jsonPath("$.name").value("First"))
        .andExpect(jsonPath("$.scopes[0]").value("exercises:read"))
        .andExpect(jsonPath("$.scopes[1]").value("sessions:read"))
        .andExpect(jsonPath("$.scopes.length()").value(2))
        .andExpect(jsonPath("$.tokenPrefix").value(first.prefixDisplay()))
        .andExpect(jsonPath("$.expiresAt").isNotEmpty())
        .andExpect(jsonPath("$.token").doesNotExist())
        .andExpect(jsonPath("$.tokenHash").doesNotExist());
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", "Bearer " + second.raw))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(second.id.toString()))
        .andExpect(jsonPath("$.name").value("Second"))
        .andExpect(jsonPath("$.scopes.length()").value(1))
        .andExpect(jsonPath("$.scopes[0]").value("analytics:read"))
        .andExpect(jsonPath("$.tokenPrefix").value(second.prefixDisplay()));
  }

  @Test
  void should_answerNotFound_when_callerIsAJwt() throws Exception {
    // Given / When / Then: there is no current token behind a JWT
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", "Bearer " + jwt()))
        .andExpect(status().isNotFound());
  }

  @Test
  void should_answerUnauthorized_when_bearerIsRevoked() throws Exception {
    // Given: a token revoked through the JWT-only management route
    String jwt = jwt();
    Created token = create(jwt, "Doomed", "\"exercises:read\"");
    mvc.perform(delete("/api/v1/api-tokens/" + token.id).header("Authorization", "Bearer " + jwt))
        .andExpect(status().isNoContent());

    // When / Then: the filter rejects it before the handler
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", "Bearer " + token.raw))
        .andExpect(status().isUnauthorized());
  }

  private String jwt() {
    UUID userId = fixture.user().id();
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    return AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }

  private Created create(String jwt, String name, String scopes) throws Exception {
    var result =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"" + name + "\",\"scopes\":[" + scopes + "]}"))
            .andExpect(status().isCreated())
            .andReturn();
    JsonNode body = json.readTree(result.getResponse().getContentAsString());
    return new Created(
        UUID.fromString(body.get("id").asText()),
        body.get("token").asText(),
        body.get("tokenPrefix").asText());
  }

  private record Created(UUID id, String raw, String created) {
    String prefixDisplay() {
      return created;
    }
  }
}
