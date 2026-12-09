package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.reprise.AbstractIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The security chain rejects a request before the dispatcher runs, so {@code
 * GlobalExceptionHandler} never sees it — without an entry point and an access-denied handler of
 * its own, the API's very first response to an unauthenticated client was an empty 403 with no
 * content type, unlike every other error in the system. These tests drive the real filter chain.
 */
@AutoConfigureMockMvc
class SecurityErrorsIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;

  @Test
  void should_return401Problem_when_requestIsUnauthenticated() throws Exception {
    // given / when / then: anonymous + denied routes to the authentication entry point,
    // and 401 — not the anonymous-flavoured 403 — is what tells a client to log in
    mockMvc
        .perform(get("/api/v1/workout-sessions"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
        .andExpect(jsonPath("$.title").value("Unauthenticated"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/unauthenticated"))
        .andExpect(jsonPath("$.instance").value("/api/v1/workout-sessions"))
        .andExpect(jsonPath("$.detail").value("Authentication is required"))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  @WithMockUser
  void should_return403Problem_when_authenticatedRequestIsDenied() throws Exception {
    // given / when / then: an authenticated principal reaching for an authority it does not
    // hold is a scope problem, rendered in the same document shape as every other error.
    // @WithMockUser is ROLE_USER; issuing invitations is the administrator's alone.
    mockMvc
        .perform(get("/api/v1/invites"))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(403))
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"))
        .andExpect(jsonPath("$.detail").value("Operation is not permitted"))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_correlateBodyTraceIdWithResponseHeader_when_securityRejectsTheRequest()
      throws Exception {
    // given / when
    MvcResult result =
        mockMvc
            .perform(get("/api/v1/workout-sessions").header("X-Request-Id", "incident-77"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("X-Request-Id", "incident-77"))
            .andReturn();

    // then: the id in the body is the id in the header is the id in the logs — the whole
    // point of having one
    JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
    assertThat(body.path("traceId").asText()).isEqualTo("incident-77");
  }
}
