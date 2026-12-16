package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.apitoken.ApiScope;
import com.reprise.fixture.AccessTokens;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Drives real MockMvc requests through the filter chain for every row in the token route table,
 * verifying that holding a single scope admits the route, missing that scope denies it, and denied
 * routes and method mismatches are refused with INSUFFICIENT_SCOPE.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.features.mcp-write-tools=true")
class ApiTokenRouteRequestIT extends AbstractIntegrationTest {

  private static final Set<String> CREATABLE_SCOPES =
      Arrays.stream(ApiScope.values()).map(ApiScope::wire).collect(Collectors.toUnmodifiableSet());

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;

  @BeforeEach
  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @ParameterizedTest
  @MethodSource("tokenRouteRows")
  void should_refuseTheRow_when_theTokenLacksItsScope(
      HttpMethod method, String path, String scopeWire) throws Exception {
    // given: a token holding every creatable scope except the one required by this row
    Set<String> scopes =
        CREATABLE_SCOPES.stream()
            .filter(scope -> !scope.equals(scopeWire))
            .collect(Collectors.toSet());
    String token = createToken(scopes);

    // when / then: missing the required scope is denied with INSUFFICIENT_SCOPE
    mvc.perform(buildRequest(method, path).header("Authorization", bearer(token)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  @ParameterizedTest
  @MethodSource("tokenRouteRows")
  void should_passTheTokenRule_when_theTokenHoldsOnlyItsScope(
      HttpMethod method, String path, String scopeWire) throws Exception {
    // given: a token holding only the single scope required by this row
    String token = createToken(scopeWire);

    // when: sending the request with the single held scope
    var result =
        mvc.perform(buildRequest(method, path).header("Authorization", bearer(token))).andReturn();

    // then: authorization admits the request past the security chain
    assertThat(result.getResponse().getStatus()).isNotIn(401, 403);
  }

  @Test
  void should_admitTheCurrentTokenRoute_when_theTokenHoldsNoScopeForIt() throws Exception {
    // given: a token holding a single unrelated scope
    String token = createToken("exercises:read");

    // when / then: GET /current needs no scope of its own
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", bearer(token)))
        .andExpect(status().isOk());
  }

  @ParameterizedTest
  @MethodSource("deniedRoutes")
  void should_refuseDeniedRoutes_when_theTokenHoldsEveryScope(HttpMethod method, String path)
      throws Exception {
    // given: a token holding all creatable scopes
    String token = createToken(CREATABLE_SCOPES);

    // when / then: denied families are refused regardless of held scopes
    mvc.perform(buildRequest(method, path).header("Authorization", bearer(token)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  @Test
  void should_refuseRequest_when_methodOrScopeMismatches() throws Exception {
    // given: tokens with specific singular scopes
    String exercisesReadToken = createToken("exercises:read");
    String sessionsReadToken = createToken("sessions:read");

    // when / then: exercises:read token cannot HEAD or DELETE /api/v1/exercises
    mvc.perform(head("/api/v1/exercises").header("Authorization", bearer(exercisesReadToken)))
        .andExpect(status().isForbidden());

    mvc.perform(delete("/api/v1/exercises").header("Authorization", bearer(exercisesReadToken)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));

    // when / then: export template requires sessions:write rather than sessions:read
    mvc.perform(
            get("/api/v1/export/sessions/template")
                .header("Authorization", bearer(sessionsReadToken)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  static Stream<Arguments> tokenRouteRows() {
    return Stream.of(
        // Exercise routes
        Arguments.of(HttpMethod.GET, "/api/v1/exercises/filters", "exercises:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/exercises", "exercises:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/exercises/" + UUID.randomUUID(), "exercises:read"),
        Arguments.of(HttpMethod.POST, "/api/v1/exercises", "exercises:write"),
        Arguments.of(HttpMethod.PATCH, "/api/v1/exercises/" + UUID.randomUUID(), "exercises:write"),
        Arguments.of(
            HttpMethod.DELETE, "/api/v1/exercises/" + UUID.randomUUID(), "exercises:write"),

        // Routine routes
        Arguments.of(HttpMethod.GET, "/api/v1/routines", "routines:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/routines/" + UUID.randomUUID(), "routines:read"),
        Arguments.of(HttpMethod.POST, "/api/v1/routines", "routines:write"),
        Arguments.of(HttpMethod.PUT, "/api/v1/routines/" + UUID.randomUUID(), "routines:write"),
        Arguments.of(HttpMethod.PATCH, "/api/v1/routines/" + UUID.randomUUID(), "routines:write"),
        Arguments.of(HttpMethod.DELETE, "/api/v1/routines/" + UUID.randomUUID(), "routines:write"),
        Arguments.of(
            HttpMethod.POST,
            "/api/v1/routines/" + UUID.randomUUID() + "/duplicate",
            "routines:write"),
        Arguments.of(
            HttpMethod.POST,
            "/api/v1/routines/from-session/" + UUID.randomUUID(),
            "routines:write"),

        // Session routes
        Arguments.of(HttpMethod.GET, "/api/v1/workout-sessions/last-values", "sessions:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/workout-sessions", "sessions:read"),
        Arguments.of(
            HttpMethod.GET, "/api/v1/workout-sessions/" + UUID.randomUUID(), "sessions:read"),
        Arguments.of(HttpMethod.POST, "/api/v1/workout-sessions", "sessions:write"),
        Arguments.of(
            HttpMethod.PUT, "/api/v1/workout-sessions/" + UUID.randomUUID(), "sessions:write"),
        Arguments.of(
            HttpMethod.PATCH, "/api/v1/workout-sessions/" + UUID.randomUUID(), "sessions:write"),
        Arguments.of(
            HttpMethod.DELETE, "/api/v1/workout-sessions/" + UUID.randomUUID(), "sessions:write"),
        Arguments.of(
            HttpMethod.POST,
            "/api/v1/workout-sessions/" + UUID.randomUUID() + "/complete",
            "sessions:write"),
        Arguments.of(
            HttpMethod.POST,
            "/api/v1/workout-sessions/" + UUID.randomUUID() + "/reopen",
            "sessions:write"),
        Arguments.of(
            HttpMethod.POST,
            "/api/v1/workout-sessions/from-routine/" + UUID.randomUUID(),
            "sessions:write"),

        // Measurement routes
        Arguments.of(HttpMethod.GET, "/api/v1/body-measurements/series", "measurements:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/body-measurements", "measurements:read"),
        Arguments.of(
            HttpMethod.GET, "/api/v1/body-measurements/" + UUID.randomUUID(), "measurements:read"),
        Arguments.of(HttpMethod.POST, "/api/v1/body-measurements", "measurements:write"),
        Arguments.of(
            HttpMethod.PUT, "/api/v1/body-measurements/" + UUID.randomUUID(), "measurements:write"),
        Arguments.of(
            HttpMethod.DELETE,
            "/api/v1/body-measurements/" + UUID.randomUUID(),
            "measurements:write"),

        // Symptom routes
        Arguments.of(HttpMethod.GET, "/api/v1/symptoms", "symptoms:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/symptoms/" + UUID.randomUUID(), "symptoms:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/symptom-issues", "symptoms:read"),
        Arguments.of(HttpMethod.POST, "/api/v1/symptoms", "symptoms:write"),
        Arguments.of(HttpMethod.PATCH, "/api/v1/symptoms/" + UUID.randomUUID(), "symptoms:write"),
        Arguments.of(HttpMethod.DELETE, "/api/v1/symptoms/" + UUID.randomUUID(), "symptoms:write"),

        // Places: the list only
        Arguments.of(HttpMethod.GET, "/api/v1/places", "places:read"),

        // Other routes
        Arguments.of(HttpMethod.GET, "/api/v1/analytics/summary", "analytics:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/analytics/progression", "analytics:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/analytics/personal-records", "analytics:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/export/sessions/template", "sessions:write"),
        Arguments.of(HttpMethod.GET, "/api/v1/export/sessions", "sessions:read"),
        Arguments.of(HttpMethod.GET, "/api/v1/export/measurements", "measurements:read"),
        Arguments.of(HttpMethod.POST, "/api/v1/import/sessions/confirm", "sessions:write"),
        Arguments.of(HttpMethod.POST, "/api/v1/import/sessions", "sessions:write"));
  }

  static Stream<Arguments> deniedRoutes() {
    return Stream.of(
        Arguments.of(HttpMethod.POST, "/api/v1/places"),
        Arguments.of(HttpMethod.PATCH, "/api/v1/places/" + UUID.randomUUID()),
        Arguments.of(HttpMethod.GET, "/api/v1/places/" + UUID.randomUUID()),
        Arguments.of(HttpMethod.GET, "/api/v1/sync"),
        Arguments.of(HttpMethod.GET, "/api/v1/sync/pull"),
        Arguments.of(HttpMethod.GET, "/api/v1/sync/status"),
        Arguments.of(HttpMethod.POST, "/api/v1/sync/push"),
        Arguments.of(HttpMethod.GET, "/api/v1/users"),
        Arguments.of(HttpMethod.GET, "/api/v1/users/me"),
        Arguments.of(HttpMethod.GET, "/api/v1/account"),
        Arguments.of(HttpMethod.POST, "/api/v1/account/deletion"),
        Arguments.of(HttpMethod.GET, "/api/v1/api-tokens"),
        Arguments.of(HttpMethod.GET, "/api/v1/api-tokens/" + UUID.randomUUID()),
        Arguments.of(HttpMethod.DELETE, "/api/v1/api-tokens/current"),
        Arguments.of(HttpMethod.POST, "/api/v1/api-tokens/current"),
        Arguments.of(HttpMethod.GET, "/api/v1/invites"),
        Arguments.of(HttpMethod.GET, "/api/v1/invites/" + UUID.randomUUID()),
        Arguments.of(HttpMethod.POST, "/api/v1/auth"),
        Arguments.of(HttpMethod.POST, "/api/v1/auth/login"),
        Arguments.of(HttpMethod.POST, "/api/v1/auth/logout"),
        Arguments.of(HttpMethod.GET, "/api/v1/export/symptoms"),
        Arguments.of(HttpMethod.GET, "/api/v1/export/archive"),
        Arguments.of(HttpMethod.GET, "/actuator"),
        Arguments.of(HttpMethod.GET, "/actuator/health"),
        Arguments.of(HttpMethod.GET, "/v3/api-docs"),
        Arguments.of(HttpMethod.GET, "/v3/api-docs/swagger-config"),
        Arguments.of(HttpMethod.GET, "/swagger-ui"),
        Arguments.of(HttpMethod.GET, "/swagger-ui/index.html"),
        Arguments.of(HttpMethod.GET, "/swagger-ui.html"),
        Arguments.of(HttpMethod.GET, "/error"));
  }

  private String createToken(Collection<String> scopes) throws Exception {
    UUID userId = fixture.user().id();
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    String jwt = AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
    String body = json.writeValueAsString(Map.of("name", "Route test", "scopes", scopes));
    var result =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", bearer(jwt))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isCreated())
            .andReturn();
    JsonNode node = json.readTree(result.getResponse().getContentAsString());
    return node.get("token").asText();
  }

  private String createToken(String... scopes) throws Exception {
    return createToken(List.of(scopes));
  }

  private AbstractMockHttpServletRequestBuilder<?> buildRequest(HttpMethod method, String path) {
    if ("/api/v1/import/sessions".equals(path)) {
      return multipart(path)
          .file(new MockMultipartFile("file", "empty.csv", "text/csv", new byte[0]));
    }
    MockHttpServletRequestBuilder builder = request(method, path);
    if (method == HttpMethod.POST || method == HttpMethod.PUT || method == HttpMethod.PATCH) {
      builder.contentType(MediaType.APPLICATION_JSON).content("{}");
    }
    return builder;
  }

  private static String bearer(String raw) {
    return "Bearer " + raw;
  }
}
