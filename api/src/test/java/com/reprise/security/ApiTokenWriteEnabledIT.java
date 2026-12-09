package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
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
import com.reprise.fixture.AccessTokens;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@TestPropertySource(properties = "app.features.mcp-write-tools=true")
class ApiTokenWriteEnabledIT extends AbstractIntegrationTest {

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
  void should_createExercise_when_tokenHasWriteScopeAndFlagIsEnabled() throws Exception {
    UUID userId = fixture.user().id();
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    String jwt = AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"Writer\",\"scopes\":[\"exercises:write\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    JsonNode token = json.readTree(created.getResponse().getContentAsString());
    assertThat(token.get("token").asText()).startsWith("rpr_live_");

    mvc.perform(
            post("/api/v1/exercises")
                .header("Authorization", "Bearer " + token.get("token").asText())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Write Enabled Exercise\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.name").value("Write Enabled Exercise"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM exercises WHERE owner_id = ? AND name = ?",
                Integer.class,
                userId,
                "Write Enabled Exercise"))
        .isOne();
  }
}
