package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OAuthPropertiesTest {

  private static final List<OAuthProperties.Client> CLIENTS =
      List.of(new OAuthProperties.Client("https://c.example/client.json", "C"));
  private static final Duration TTL = Duration.ofHours(1);

  private static OAuthProperties build(String issuer, String resource) {
    return new OAuthProperties(URI.create(issuer), URI.create(resource), TTL, TTL, CLIENTS);
  }

  @Test
  void should_accept_when_httpsIssuerAndResourceHavePathRules() {
    // Given / When
    OAuthProperties props = build("https://app.reprise.fyi", "https://app.reprise.fyi/mcp");

    // Then
    assertThat(props.issuerString()).isEqualTo("https://app.reprise.fyi");
    assertThat(props.resourceString()).isEqualTo("https://app.reprise.fyi/mcp");
    assertThat(props.client("https://c.example/client.json")).isPresent();
    assertThat(props.client("https://c.example/client.json/")).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"localhost", "127.0.0.1"})
  void should_acceptLoopbackHttp_when_devDefaults(String host) {
    // Given / When / Then
    assertThat(build("http://" + host + ":8080", "http://" + host + ":8090/mcp")).isNotNull();
  }

  @Test
  void should_refuse_when_httpOnNonLoopbackHost() {
    // Given / When / Then
    assertThatThrownBy(() -> build("http://example.com", "https://example.com/mcp"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth.issuer");
    assertThatThrownBy(() -> build("https://example.com", "http://example.com/mcp"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth.resource");
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://h/x", "https://h/"})
  void should_refuse_when_issuerHasPath(String issuer) {
    // Given / When / Then
    assertThatThrownBy(() -> build(issuer, "https://h/mcp"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth.issuer");
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://h", "https://h/"})
  void should_refuse_when_resourceHasNoPath(String resource) {
    // Given / When / Then
    assertThatThrownBy(() -> build("https://h", resource))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth.resource");
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://u@h", "https://h?q=1", "https://h#f"})
  void should_refuse_when_issuerHasUserinfoQueryOrFragment(String issuer) {
    // Given / When / Then
    assertThatThrownBy(() -> build(issuer, "https://h/mcp"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth.issuer");
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://u@h/mcp", "https://h/mcp?q=1", "https://h/mcp#f"})
  void should_refuse_when_resourceHasUserinfoQueryOrFragment(String resource) {
    // Given / When / Then
    assertThatThrownBy(() -> build("https://h", resource))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth.resource");
  }

  @Test
  void should_refuse_when_noClients() {
    // Given / When / Then
    assertThatThrownBy(
            () ->
                new OAuthProperties(
                    URI.create("https://h"), URI.create("https://h/mcp"), TTL, TTL, List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth.clients");
  }

  @Test
  void should_refuse_when_ttlNotPositive() {
    // Given / When / Then
    assertThatThrownBy(
            () ->
                new OAuthProperties(
                    URI.create("https://h"),
                    URI.create("https://h/mcp"),
                    Duration.ZERO,
                    TTL,
                    CLIENTS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth");
    assertThatThrownBy(
            () ->
                new OAuthProperties(
                    URI.create("https://h"),
                    URI.create("https://h/mcp"),
                    TTL,
                    Duration.ofSeconds(-1),
                    CLIENTS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("app.oauth");
  }
}
