package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.security.JwtService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@Import(StubClientMetadata.class)
class TokenIT extends AbstractIntegrationTest {

  private static final String CLIENT = StubClientMetadata.CHATGPT;
  private static final String REDIRECT = AuthorizeIT.REDIRECT;
  private static final String SCOPES = "[\"sessions:read\",\"exercises:read\"]";
  private static final AtomicInteger ADDRESS = new AtomicInteger();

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

  // ---- helpers ----

  private static Map<String, String> redeemForm(String code) {
    Map<String, String> form = new HashMap<>();
    form.put("grant_type", "authorization_code");
    form.put("code", code);
    form.put("client_id", CLIENT);
    form.put("redirect_uri", REDIRECT);
    form.put("code_verifier", OAuthFlow.VERIFIER);
    return form;
  }

  private static Map<String, String> refreshForm(String refresh) {
    Map<String, String> form = new HashMap<>();
    form.put("grant_type", "refresh_token");
    form.put("refresh_token", refresh);
    form.put("client_id", CLIENT);
    return form;
  }

  /** A null value removes the parameter. Each call comes from its own address (rate limit). */
  private ResultActions token(Map<String, String> form) throws Exception {
    MockHttpServletRequestBuilder request =
        post("/api/v1/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED);
    form.forEach((k, v) -> request.param(k, v));
    request.with(
        r -> {
          r.setRemoteAddr("10.1.0." + ADDRESS.incrementAndGet());
          return r;
        });
    return mvc.perform(request);
  }

  private static Map<String, String> with(Map<String, String> form, String key, String value) {
    Map<String, String> copy = new HashMap<>(form);
    if (value == null) {
      copy.remove(key);
    } else {
      copy.put(key, value);
    }
    return copy;
  }

  private JsonNode redeemed() throws Exception {
    String code = flow.code(fixture.user().id(), SCOPES);
    return body(token(redeemForm(code)).andExpect(status().isOk()).andReturn());
  }

  private JsonNode body(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString());
  }

  private ResultActions refresh(String refresh) throws Exception {
    return token(refreshForm(refresh));
  }

  private void assertInvalidGrant(ResultActions result) throws Exception {
    result
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.error").value("invalid_grant"));
  }

  private int liveGrants() {
    return jdbc.queryForObject(
        "select count(*) from oauth_grants where revoked_at is null", Integer.class);
  }

  private boolean grantRevoked() {
    return jdbc.queryForObject(
            "select count(*) from oauth_grants where revoked_at is not null", Integer.class)
        == 1;
  }

  @Test
  void should_refuseInvalidGrantAndPersistNothing_when_deletionPendingAtRedeem() throws Exception {
    // Given: a code approved, then deletion pending without the grant sweep
    UUID userId = fixture.user().id();
    String code = flow.code(userId, SCOPES);
    jdbc.update("update users set deletion_requested_at = now() where id = ?", userId);

    // When
    ResultActions result = token(redeemForm(code));

    // Then
    assertInvalidGrant(result);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from oauth_grants where user_id = ?", Integer.class, userId))
        .isZero();
  }

  // ---- authorization_code ----

  @Test
  void should_issueTokens_when_codeRedeemed() throws Exception {
    // Given
    UUID userId = fixture.user().id();
    String code = flow.code(userId, SCOPES);

    // When
    MvcResult result =
        token(redeemForm(code))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().string("Pragma", "no-cache"))
            .andExpect(jsonPath("$.token_type").value("Bearer"))
            .andExpect(jsonPath("$.expires_in").value(3600))
            .andExpect(jsonPath("$.scope").value("exercises:read sessions:read"))
            .andReturn();

    // Then
    JsonNode node = body(result);
    assertThat(node.get("access_token").asText()).matches("^rpr_oat_[A-Za-z0-9_-]{43}$");
    assertThat(node.get("refresh_token").asText()).matches("^rpr_ort_[A-Za-z0-9_-]{43}$");
    Map<String, Object> grant = jdbc.queryForMap("select * from oauth_grants");
    assertThat(grant.get("user_id")).isEqualTo(userId);
    assertThat(grant.get("client_id")).isEqualTo(CLIENT);
    assertThat(grant.get("redirect_uri")).isEqualTo(REDIRECT);
    assertThat(grant.get("resource")).isEqualTo("http://localhost:8090/mcp");
    assertThat(jdbc.queryForList("select scope from oauth_grant_scopes", String.class))
        .containsExactlyInAnyOrder("sessions:read", "exercises:read");
    assertThat(jdbc.queryForList("select kind from oauth_tokens order by kind", String.class))
        .containsExactly("ACCESS", "REFRESH");
  }

  @Test
  void should_refuse_when_verifierWrong() throws Exception {
    // Given
    String code = flow.code(fixture.user().id(), SCOPES);

    // When / Then
    assertInvalidGrant(token(with(redeemForm(code), "code_verifier", "A".repeat(43))));
    assertThat(jdbc.queryForObject("select count(*) from oauth_grants", Integer.class)).isZero();
  }

  @Test
  void should_refuse_when_redirectUriDiffers() throws Exception {
    // Given
    String code = flow.code(fixture.user().id(), SCOPES);

    // When / Then
    assertInvalidGrant(token(with(redeemForm(code), "redirect_uri", "https://evil.example/cb")));
  }

  @Test
  void should_refuse_when_clientIdDiffers() throws Exception {
    // Given
    String code = flow.code(fixture.user().id(), SCOPES);

    // When / Then
    assertInvalidGrant(token(with(redeemForm(code), "client_id", StubClientMetadata.CLAUDE)));
  }

  @Test
  void should_refuse_when_resourceDiffers() throws Exception {
    // Given
    String code = flow.code(fixture.user().id(), SCOPES);

    // When / Then
    token(with(redeemForm(code), "resource", "https://other.example/mcp"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_target"));
  }

  @Test
  void should_revokeGrant_when_codeReplayed() throws Exception {
    // Given
    String code = flow.code(fixture.user().id(), SCOPES);
    token(redeemForm(code)).andExpect(status().isOk());
    assertThat(liveGrants()).isEqualTo(1);

    // When
    ResultActions replay = token(redeemForm(code));

    // Then
    assertInvalidGrant(replay);
    assertThat(grantRevoked()).isTrue();
  }

  // ---- refresh_token ----

  @Test
  void should_rotate_when_refreshed() throws Exception {
    // Given
    JsonNode first = redeemed();

    // When
    JsonNode second =
        body(
            refresh(first.get("refresh_token").asText())
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn());

    // Then
    assertThat(second.get("access_token").asText())
        .isNotEqualTo(first.get("access_token").asText());
    assertThat(second.get("refresh_token").asText())
        .isNotEqualTo(first.get("refresh_token").asText());
    assertThat(second.get("refresh_token").asText()).startsWith("rpr_ort_");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from oauth_tokens where kind = 'REFRESH' and spent_at is not null",
                Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from oauth_tokens", Integer.class))
        .isEqualTo(4);
    assertThat(liveGrants()).isEqualTo(1);
  }

  @Test
  void should_revokeGrant_when_spentRefreshReused() throws Exception {
    // Given
    JsonNode first = redeemed();
    String r1 = first.get("refresh_token").asText();
    String r2 =
        body(refresh(r1).andExpect(status().isOk()).andReturn()).get("refresh_token").asText();

    // When
    ResultActions reuse = refresh(r1);

    // Then
    assertInvalidGrant(reuse);
    assertThat(grantRevoked()).isTrue();
    assertInvalidGrant(refresh(r2));
  }

  @Test
  void should_revokeGrant_when_olderGenerationReused() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();
    String r2 =
        body(refresh(r1).andExpect(status().isOk()).andReturn()).get("refresh_token").asText();
    String r3 =
        body(refresh(r2).andExpect(status().isOk()).andReturn()).get("refresh_token").asText();

    // When
    ResultActions reuse = refresh(r1);

    // Then
    assertInvalidGrant(reuse);
    assertThat(grantRevoked()).isTrue();
    assertInvalidGrant(refresh(r3));
  }

  @Test
  void should_refuse_when_refreshExpired() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();
    jdbc.update(
        "update oauth_tokens set expires_at = now() - interval '1 minute' where kind = 'REFRESH'");

    // When / Then
    assertInvalidGrant(refresh(r1));
  }

  @Test
  void should_refuse_when_accessTokenPresentedAsRefresh() throws Exception {
    // Given
    String access = redeemed().get("access_token").asText();

    // When / Then
    assertInvalidGrant(refresh(access));
  }

  @Test
  void should_refuse_when_refreshUnknownOrMissing() throws Exception {
    // Given / When / Then
    assertInvalidGrant(refresh("rpr_ort_" + "A".repeat(43)));
    assertInvalidGrant(token(with(refreshForm("x"), "refresh_token", null)));
  }

  @Test
  void should_refuse_when_refreshClientDiffers() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();

    // When / Then
    assertInvalidGrant(token(with(refreshForm(r1), "client_id", StubClientMetadata.CLAUDE)));
    assertThat(liveGrants()).isEqualTo(1);
  }

  @Test
  void should_refuse_when_refreshResourceDiffers() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();

    // When / Then
    token(with(refreshForm(r1), "resource", "https://other.example/mcp"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_target"));
  }

  @Test
  void should_refuse_when_refreshGrantRevoked() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();
    jdbc.update("update oauth_grants set revoked_at = now()");

    // When / Then
    assertInvalidGrant(refresh(r1));
  }

  @Test
  void should_keepGrantScopes_when_refreshAsksForSubset() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();

    // When / Then: RFC 6749 section 6, the scope is not permanently narrowed
    token(with(refreshForm(r1), "scope", "sessions:read"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scope").value("exercises:read sessions:read"));
    assertThat(jdbc.queryForList("select scope from oauth_grant_scopes", String.class))
        .containsExactlyInAnyOrder("sessions:read", "exercises:read");
  }

  @Test
  void should_ignoreOfflineAccess_when_refreshEchoesIt() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();

    // When / Then
    token(with(refreshForm(r1), "scope", "sessions:read offline_access"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scope").value("exercises:read sessions:read"));
  }

  @Test
  void should_treatEmptyParametersAsOmitted_when_redeemingAndRefreshing() throws Exception {
    // Given
    String code = flow.code(fixture.user().id(), SCOPES);

    // When
    JsonNode first =
        body(token(with(redeemForm(code), "resource", "")).andExpect(status().isOk()).andReturn());

    // Then
    Map<String, String> refresh =
        with(refreshForm(first.get("refresh_token").asText()), "resource", "");
    refresh.put("scope", "");
    token(refresh).andExpect(status().isOk());
  }

  @Test
  void should_refuse_when_queryStringPresent() throws Exception {
    // Given
    String code = flow.code(fixture.user().id(), SCOPES);

    // When / Then
    mvc.perform(
            post("/api/v1/oauth/token?code=" + code)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "authorization_code"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.error").value("invalid_request"));
  }

  @Test
  void should_refuse_when_parameterRepeated() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();

    // When / Then
    mvc.perform(
            post("/api/v1/oauth/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "refresh_token")
                .param("client_id", CLIENT)
                .param("refresh_token", r1, r1))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.error").value("invalid_request"));
  }

  @Test
  void should_refuse_when_refreshWidensScope() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();

    // When / Then
    token(with(refreshForm(r1), "scope", "sessions:read routines:write"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_scope"));
    token(with(refreshForm(r1), "scope", "nonsense"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_scope"));
    assertThat(liveGrants()).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from oauth_tokens where spent_at is not null", Integer.class))
        .isZero();
  }

  // ---- protocol errors ----

  @Test
  void should_refuse_when_unsupportedGrantType() throws Exception {
    // Given / When / Then
    token(Map.of("grant_type", "password", "client_id", CLIENT))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("unsupported_grant_type"))
        .andExpect(header().string("Cache-Control", "no-store"));
    token(Map.of("client_id", CLIENT))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("unsupported_grant_type"));
  }

  @Test
  void should_refuse_when_clientUnknown() throws Exception {
    // Given
    String code = flow.code(fixture.user().id(), SCOPES);
    String unknown = "https://evil.example/client.json";

    // When / Then
    token(with(redeemForm(code), "client_id", unknown))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error").value("invalid_client"));
    token(with(refreshForm("rpr_ort_x"), "client_id", unknown))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error").value("invalid_client"));
    token(with(redeemForm(code), "client_id", null))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error").value("invalid_client"));
  }

  @Test
  void should_refuse415_when_jsonBody() throws Exception {
    // Given / When / Then
    mvc.perform(
            post("/api/v1/oauth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"grant_type\":\"refresh_token\"}"))
        .andExpect(status().isUnsupportedMediaType());
  }

  // ---- concurrency ----

  @Test
  @Timeout(60)
  void should_serialize_when_twoRefreshesRace() throws Exception {
    // Given
    String r1 = redeemed().get("refresh_token").asText();
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<MvcResult>> results = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        results.add(
            pool.submit(
                () -> {
                  go.await();
                  return refresh(r1).andReturn();
                }));
      }

      // When
      go.countDown();
      int ok = 0;
      int refused = 0;
      for (Future<MvcResult> f : results) {
        MvcResult r = f.get(30, TimeUnit.SECONDS);
        if (r.getResponse().getStatus() == 200) {
          ok++;
        } else {
          refused++;
          assertThat(r.getResponse().getStatus()).isEqualTo(400);
          assertThat(body(r).get("error").asText()).isEqualTo("invalid_grant");
        }
      }

      // Then
      assertThat(ok).isEqualTo(1);
      assertThat(refused).isEqualTo(1);
      assertThat(grantRevoked()).isTrue();
    } finally {
      pool.shutdownNow();
    }
  }
}
