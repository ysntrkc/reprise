package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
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
import org.springframework.test.web.servlet.ResultActions;

import com.reprise.AbstractIntegrationTest;
import com.reprise.apitoken.ApiScope;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@Import(StubClientMetadata.class)
class ConsentIT extends AbstractIntegrationTest {

  private static final String REDIRECT = AuthorizeIT.REDIRECT;
  private static final String ISS = "iss=http%3A%2F%2Flocalhost%3A8080";

  @Autowired private MockMvc mvc;
  @Autowired private ClientRegistry registry;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;

  @BeforeEach
  @AfterEach
  void reset() {
    StubClientMetadata.reset();
    registry.clearCaches();
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  private String jwt(UUID userId) {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    return AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }

  private String openRequest(Map<String, String> overrides) throws Exception {
    String location =
        mvc.perform(AuthorizeIT.authorizeRequest(overrides))
            .andExpect(status().isFound())
            .andReturn()
            .getResponse()
            .getHeader("Location");
    return location.substring(location.indexOf('=') + 1);
  }

  private ResultActions read(String id, String jwt) throws Exception {
    return mvc.perform(
        get("/api/v1/oauth/requests/" + id).header("Authorization", "Bearer " + jwt));
  }

  private ResultActions approve(String id, String jwt, String scopesJson) throws Exception {
    return mvc.perform(
        post("/api/v1/oauth/requests/" + id + "/approve")
            .header("Authorization", "Bearer " + jwt)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"scopes\":" + scopesJson + "}"));
  }

  @Test
  void should_describeRequest_when_ownerReads() throws Exception {
    // Given
    String jwt = jwt(fixture.user().id());
    String id = openRequest(Map.of());

    // When / Then
    read(id, jwt)
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.clientName").value("ChatGPT"))
        .andExpect(jsonPath("$.clientHost").value("chatgpt.com"))
        .andExpect(jsonPath("$.redirectHost").value("chatgpt.com"))
        .andExpect(jsonPath("$.loopback").value(false))
        .andExpect(jsonPath("$.requestedScopes[0]").value("exercises:read"))
        .andExpect(jsonPath("$.requestedScopes[1]").value("sessions:read"))
        .andExpect(jsonPath("$.requestedScopes.length()").value(2))
        .andExpect(jsonPath("$.unavailableScopes.length()").value(0))
        .andExpect(jsonPath("$.expiresAt").isNotEmpty());
  }

  @Test
  void should_fallBackToAllGrantable_when_onlySymptomScopesRequested() throws Exception {
    // Given
    String jwt = jwt(fixture.user().id());
    String id = openRequest(Map.of("scope", "symptoms:read"));

    // When / Then
    read(id, jwt)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.requestedScopes.length()").value(GrantableScopes.ALL.size()))
        .andExpect(jsonPath("$.unavailableScopes[0]").value("symptoms:read"))
        .andExpect(jsonPath("$.unavailableScopes.length()").value(1));
    assertThat(GrantableScopes.ALL).hasSize(10);
  }

  @Test
  void should_answer404_when_secondUserReadsABoundRequest() throws Exception {
    // Given: the first user binds it
    String first = jwt(fixture.user().id());
    String second = jwt(fixture.user().id());
    String id = openRequest(Map.of());
    read(id, first).andExpect(status().isOk());

    // When / Then
    read(id, second).andExpect(status().isNotFound());
    read(id, first).andExpect(status().isOk());
  }

  @Test
  void should_answer404_when_unknownOrExpired() throws Exception {
    // Given / When / Then
    read("AAAAAAAAAAAAAAAAAAAAAA", jwt(fixture.user().id())).andExpect(status().isNotFound());
  }

  @Test
  void should_returnRedirectWithCodeStateIss_when_approved() throws Exception {
    // Given
    String jwt = jwt(fixture.user().id());
    String id = openRequest(Map.of());
    read(id, jwt);

    // When
    String body =
        approve(id, jwt, "[\"sessions:read\"]")
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    // Then
    JsonNode node = json.readTree(body);
    String redirectTo = node.get("redirectTo").asText();
    assertThat(redirectTo).startsWith(REDIRECT + "?code=").contains("&state=xyz&" + ISS);
  }

  @Test
  void should_answer401AndIssueNoCode_when_jwtPredatesACredentialsChange() throws Exception {
    // Given: a token minted before the credentials changed
    UUID user = fixture.user().id();
    String stale = jwt(user);
    String id = openRequest(Map.of());
    read(id, stale);
    jdbc.update(
        "update users set credentials_changed_at = credentials_changed_at + interval '1 second'"
            + " where id = ?",
        user);

    // When / Then
    approve(id, stale, "[\"sessions:read\"]").andExpect(status().isUnauthorized());
  }

  @Test
  void should_answer422AndIssueNoCode_when_accountDeletionIsPending() throws Exception {
    // Given
    UUID user = fixture.user().id();
    String jwt = jwt(user);
    String id = openRequest(Map.of());
    read(id, jwt);
    jdbc.update("update users set deletion_requested_at = now() where id = ?", user);

    // When / Then
    approve(id, jwt, "[\"sessions:read\"]")
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.detail").value("Account deletion is pending"));
  }

  @Test
  void should_refuse400_when_approvingScopesOutsideTheRequest() throws Exception {
    // Given
    String jwt = jwt(fixture.user().id());
    String id = openRequest(Map.of("scope", "sessions:read symptoms:read"));
    read(id, jwt);

    // When / Then
    approve(id, jwt, "[\"symptoms:read\"]").andExpect(status().isBadRequest());
    approve(id, jwt, "[\"routines:write\"]").andExpect(status().isBadRequest());
    approve(id, jwt, "[]").andExpect(status().isBadRequest());
    approve(id, jwt, "[\"nonsense\"]").andExpect(status().isBadRequest());
    approve(id, jwt, "[\"sessions:read\"]").andExpect(status().isOk());
  }

  @Test
  void should_consumeOnce_when_approvedTwice() throws Exception {
    // Given
    String jwt = jwt(fixture.user().id());
    String id = openRequest(Map.of());
    read(id, jwt);
    approve(id, jwt, "[\"sessions:read\"]").andExpect(status().isOk());

    // When / Then
    approve(id, jwt, "[\"sessions:read\"]").andExpect(status().isNotFound());
  }

  @Test
  void should_redirectAccessDenied_when_denied() throws Exception {
    // Given
    String jwt = jwt(fixture.user().id());
    String id = openRequest(Map.of());
    read(id, jwt);

    // When
    String body =
        mvc.perform(
                post("/api/v1/oauth/requests/" + id + "/deny")
                    .header("Authorization", "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    // Then
    String redirectTo = json.readTree(body).get("redirectTo").asText();
    assertThat(redirectTo).contains("error=access_denied").contains("state=xyz").contains(ISS);
    read(id, jwt).andExpect(status().isNotFound());
  }

  @Test
  void should_refuse_when_calledWithAPersonalToken() throws Exception {
    // Given: a personal token holding every grantable scope
    String jwt = jwt(fixture.user().id());
    String scopes =
        GrantableScopes.ALL.stream()
            .map(ApiScope::wire)
            .map(s -> "\"" + s + "\"")
            .collect(java.util.stream.Collectors.joining(","));
    String created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"All\",\"scopes\":[" + scopes + "]}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String raw = json.readTree(created).get("token").asText();
    assertThat(raw).startsWith("rpr_live_");
    String id = openRequest(Map.of());

    // When / Then
    read(id, raw).andExpect(status().isForbidden());
    approve(id, raw, "[\"sessions:read\"]").andExpect(status().isForbidden());
    mvc.perform(
            post("/api/v1/oauth/requests/" + id + "/deny").header("Authorization", "Bearer " + raw))
        .andExpect(status().isForbidden());
  }

  @Test
  void should_answer401_when_anonymous() throws Exception {
    // Given
    String id = openRequest(Map.of());

    // When / Then
    mvc.perform(get("/api/v1/oauth/requests/" + id)).andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/v1/oauth/requests/" + id + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"scopes\":[\"sessions:read\"]}"))
        .andExpect(status().isUnauthorized());
    mvc.perform(post("/api/v1/oauth/requests/" + id + "/deny"))
        .andExpect(status().isUnauthorized());
  }
}
