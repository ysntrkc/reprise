package com.reprise.oauth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Drives authorize, consent read and consent approve through MockMvc and returns the authorization
 * code. Shared by the token-endpoint tests and the resource-server tests.
 */
final class OAuthFlow {

  static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";

  private static final AtomicInteger ADDRESS = new AtomicInteger();

  private final MockMvc mvc;
  private final JdbcTemplate jdbc;
  private final JwtService jwtService;
  private final ObjectMapper json;

  OAuthFlow(MockMvc mvc, JdbcTemplate jdbc, JwtService jwtService, ObjectMapper json) {
    this.mvc = mvc;
    this.jdbc = jdbc;
    this.jwtService = jwtService;
    this.json = json;
  }

  String jwt(UUID userId) {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    return AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }

  /** Authorizes with the default request, approving the given scopes JSON array. */
  String code(UUID userId, String scopesJson) throws Exception {
    return code(userId, Map.of(), scopesJson);
  }

  String code(UUID userId, Map<String, String> authorizeOverrides, String scopesJson)
      throws Exception {
    String jwt = jwt(userId);
    String location =
        mvc.perform(AuthorizeIT.authorizeRequest(authorizeOverrides))
            .andExpect(status().isFound())
            .andReturn()
            .getResponse()
            .getHeader("Location");
    String id = location.substring(location.indexOf('=') + 1);
    mvc.perform(get("/api/v1/oauth/requests/" + id).header("Authorization", "Bearer " + jwt))
        .andExpect(status().isOk());
    String body =
        mvc.perform(
                post("/api/v1/oauth/requests/" + id + "/approve")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"scopes\":" + scopesJson + "}"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String redirectTo = json.readTree(body).get("redirectTo").asText();
    return UriComponentsBuilder.fromUriString(redirectTo).build().getQueryParams().getFirst("code");
  }

  /**
   * Runs the whole flow and redeems the code: the JSON token response. Each call comes from its own
   * remote address, so the token endpoint's per-IP limiter never trips.
   */
  JsonNode tokens(UUID userId, String scopesJson) throws Exception {
    String requested = String.join(" ", json.readValue(scopesJson, String[].class));
    String code = code(userId, Map.of("scope", requested), scopesJson);
    String body =
        mvc.perform(
                post("/api/v1/oauth/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .param("grant_type", "authorization_code")
                    .param("code", code)
                    .param("client_id", StubClientMetadata.CHATGPT)
                    .param("redirect_uri", AuthorizeIT.REDIRECT)
                    .param("code_verifier", VERIFIER)
                    .with(
                        r -> {
                          r.setRemoteAddr("10.2.0." + ADDRESS.incrementAndGet());
                          return r;
                        }))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return json.readTree(body);
  }
}
