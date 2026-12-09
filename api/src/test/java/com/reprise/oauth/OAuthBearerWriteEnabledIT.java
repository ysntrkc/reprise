package com.reprise.oauth;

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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.security.JwtService;

import tools.jackson.databind.ObjectMapper;

/** The switch-on half of {@link OAuthBearerIT}'s write-switch case. */
@AutoConfigureMockMvc
@Import(StubClientMetadata.class)
@TestPropertySource(properties = "app.features.mcp-write-tools=true")
class OAuthBearerWriteEnabledIT extends AbstractIntegrationTest {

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
  void should_reportWriteToolsEnabled_when_switchOnForAnOAuthToken() throws Exception {
    // Given
    String token =
        flow.tokens(fixture.user().id(), "[\"sessions:write\"]").get("access_token").asText();

    // When / Then
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.writeToolsEnabled").value(true));
  }

  @Test
  void should_createSession_when_writeScopeGrantedAndSwitchOn() throws Exception {
    // Given
    String token =
        flow.tokens(fixture.user().id(), "[\"sessions:write\"]").get("access_token").asText();
    UUID id = UUID.randomUUID();

    // When / Then
    mvc.perform(
            post("/api/v1/workout-sessions")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"%s\",\"performedOn\":\"2026-08-15\"}".formatted(id)))
        .andExpect(status().is2xxSuccessful());
  }
}
