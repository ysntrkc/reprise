package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RedirectUrisTest {

  private static final List<String> CHATGPT =
      List.of("https://chatgpt.com/connector_platform_oauth_redirect");
  private static final List<String> LOOPBACK =
      List.of("http://localhost/callback", "http://127.0.0.1/callback");

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "https://chatgpt.com/connector_platform_oauth_redirect|chatgpt|true",
        "https://chatgpt.com/connector_platform_oauth_redirect?x=1|chatgpt|false",
        "https://chatgpt.com/connector_platform_oauth_redirect/|chatgpt|false",
        "https://chatgpt.com:443/connector_platform_oauth_redirect|chatgpt|false",
        "http://localhost:53682/callback|loopback|true",
        "http://localhost/callback|loopback|true",
        "http://127.0.0.1:3118/callback|loopback|true",
        "http://[::1]:3118/callback|loopback|false",
        "http://localhost:3118/other|loopback|false",
        "http://localhost:3118/callback?a=b|loopback|false",
        "https://localhost:3118/callback|loopback|false",
        "http://localhost.evil.com:3118/callback|loopback|false",
        "http://user@localhost:3118/callback|loopback|false",
        "http://localhost:3118/callback#f|loopback|false",
        "not a uri|loopback|false"
      })
  void should_matchAsExpected_when_requestedAgainstDeclared(
      String requested, String set, boolean expected) {
    // Given
    List<String> declared = set.equals("chatgpt") ? CHATGPT : LOOPBACK;

    // When
    boolean result = RedirectUris.matches(requested, declared);

    // Then
    assertThat(result).isEqualTo(expected);
  }

  @Test
  void should_detectLoopback_when_hostIsLoopbackOverHttp() {
    // Given / When / Then
    assertThat(RedirectUris.isLoopback(URI.create("http://[::1]:1/x"))).isTrue();
    assertThat(RedirectUris.isLoopback(URI.create("https://localhost/x"))).isFalse();
  }
}
