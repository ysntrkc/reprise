package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.util.UriComponentsBuilder;

import com.reprise.AbstractIntegrationTest;

@AutoConfigureMockMvc
@Import(StubClientMetadata.class)
class AuthorizeIT extends AbstractIntegrationTest {

  static final String CHATGPT = StubClientMetadata.CHATGPT;
  static final String REDIRECT = "https://chatgpt.com/connector_platform_oauth_redirect";
  static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

  @Autowired private MockMvc mvc;
  @Autowired private ClientRegistry registry;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  @AfterEach
  void reset() {
    StubClientMetadata.reset();
    registry.clearCaches();
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  static Map<String, String> defaults() {
    Map<String, String> p = new LinkedHashMap<>();
    p.put("response_type", "code");
    p.put("client_id", CHATGPT);
    p.put("redirect_uri", REDIRECT);
    p.put("state", "xyz");
    p.put("code_challenge", CHALLENGE);
    p.put("code_challenge_method", "S256");
    p.put("resource", "http://localhost:8090/mcp");
    p.put("scope", "sessions:read exercises:read");
    return p;
  }

  private static final AtomicInteger ADDRESS = new AtomicInteger();

  /** A null override removes the parameter. Each request comes from its own remote address. */
  static MockHttpServletRequestBuilder authorizeRequest(Map<String, String> overrides) {
    Map<String, String> p = defaults();
    overrides.forEach(
        (k, v) -> {
          if (v == null) {
            p.remove(k);
          } else {
            p.put(k, v);
          }
        });
    MockHttpServletRequestBuilder request =
        get("/api/v1/oauth/authorize")
            .with(
                r -> {
                  r.setRemoteAddr("10.4.0." + ADDRESS.incrementAndGet());
                  return r;
                });
    p.forEach(request::param);
    return request;
  }

  private ResultActions authorize(Map<String, String> overrides) throws Exception {
    return mvc.perform(authorizeRequest(overrides));
  }

  private static Map<String, String> with(String key, String value) {
    Map<String, String> m = new HashMap<>();
    m.put(key, value);
    return m;
  }

  private void assertUntrusted(Map<String, String> overrides) throws Exception {
    authorize(overrides)
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/plain")))
        .andExpect(header().doesNotExist("Location"));
  }

  @Test
  void should_answer400_when_clientIsUnknown() throws Exception {
    assertUntrusted(with("client_id", "https://evil.example/client.json"));
  }

  @Test
  void should_answer400_when_clientIdIsMissing() throws Exception {
    assertUntrusted(with("client_id", null));
  }

  @Test
  void should_answer400_when_redirectUriIsUndeclared() throws Exception {
    assertUntrusted(with("redirect_uri", "https://evil.example/cb"));
  }

  @Test
  void should_answer400_when_fetcherFails() throws Exception {
    // Given
    StubClientMetadata.FAILING.add(StubClientMetadata.CHATGPT);

    // When / Then
    assertUntrusted(Map.of());
  }

  private void assertErrorRedirect(Map<String, String> overrides, String error) throws Exception {
    String location =
        authorize(overrides)
            .andExpect(status().isFound())
            .andReturn()
            .getResponse()
            .getHeader("Location");
    URI uri = URI.create(location);
    assertThat(location).startsWith(REDIRECT + "?");
    var query = UriComponentsBuilder.fromUri(uri).build().getQueryParams();
    assertThat(query.getFirst("error")).isEqualTo(error);
    assertThat(query.getFirst("state")).isEqualTo("xyz");
    assertThat(query.getFirst("iss")).isEqualTo("http%3A%2F%2Flocalhost%3A8080");
  }

  @Test
  void should_redirectUnsupportedResponseType_when_responseTypeIsToken() throws Exception {
    assertErrorRedirect(with("response_type", "token"), "unsupported_response_type");
  }

  @Test
  void should_redirectInvalidRequest_when_noCodeChallenge() throws Exception {
    assertErrorRedirect(with("code_challenge", null), "invalid_request");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "short",
        "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-c", // 42 characters
        "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cMA", // 44 characters
        "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw+cM" // standard base64, not base64url
      })
  void should_redirectInvalidRequest_when_challengeMalformed(String challenge) throws Exception {
    assertErrorRedirect(with("code_challenge", challenge), "invalid_request");
  }

  @Test
  void should_redirectInvalidRequest_when_challengeMethodIsPlain() throws Exception {
    assertErrorRedirect(with("code_challenge_method", "plain"), "invalid_request");
  }

  @Test
  void should_redirectInvalidRequest_when_noChallengeMethod() throws Exception {
    assertErrorRedirect(with("code_challenge_method", null), "invalid_request");
  }

  @Test
  void should_redirectInvalidTarget_when_resourceIsElsewhere() throws Exception {
    assertErrorRedirect(with("resource", "https://elsewhere/mcp"), "invalid_target");
  }

  @Test
  void should_redirectToConsent_when_valid() throws Exception {
    // Given / When / Then
    authorize(Map.of())
        .andExpect(status().isFound())
        .andExpect(
            header()
                .string(
                    "Location",
                    org.hamcrest.Matchers.matchesPattern(
                        "^/oauth/consent\\?request=[A-Za-z0-9_-]{22}$")))
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().string("Referrer-Policy", "no-referrer"));
  }

  @Test
  void should_acceptAbsentResource_when_omitted() throws Exception {
    authorize(with("resource", null))
        .andExpect(status().isFound())
        .andExpect(
            header()
                .string("Location", org.hamcrest.Matchers.startsWith("/oauth/consent?request=")));
  }

  @Test
  void should_answer429_when_oneAddressExceedsSixtyAuthorizeCallsAMinute() throws Exception {
    // Given
    for (int i = 0; i < 60; i++) {
      mvc.perform(authorizeRequest(Map.of()).with(from("10.4.250.1")))
          .andExpect(status().isFound());
    }

    // When / Then
    mvc.perform(authorizeRequest(Map.of()).with(from("10.4.250.1")))
        .andExpect(status().isTooManyRequests());
    mvc.perform(authorizeRequest(Map.of()).with(from("10.4.250.2"))).andExpect(status().isFound());
  }

  private static RequestPostProcessor from(String address) {
    return r -> {
      r.setRemoteAddr(address);
      return r;
    };
  }
}
