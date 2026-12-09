package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RedirectsTest {

  @Test
  void should_appendWithAmpersand_when_redirectAlreadyHasQuery() {
    // Given / When
    String url = Redirects.success("http://localhost:5/callback?x=1", "C", "S", "https://i");

    // Then
    assertThat(url).isEqualTo("http://localhost:5/callback?x=1&code=C&state=S&iss=https%3A%2F%2Fi");
  }

  @Test
  void should_appendWithQuestionMark_when_redirectHasNoQuery() {
    // Given / When
    String url = Redirects.success("https://a.example/cb", "C", "S", "https://i");

    // Then
    assertThat(url).isEqualTo("https://a.example/cb?code=C&state=S&iss=https%3A%2F%2Fi");
  }

  @Test
  void should_encodeState_when_itHasReservedCharacters() {
    // Given / When
    String url = Redirects.success("https://a.example/cb", "C", "a b&c=d", "https://i");

    // Then
    assertThat(url).contains("state=a%20b%26c%3Dd&iss=");
  }

  @Test
  void should_omitState_when_absent() {
    // Given / When
    String url = Redirects.success("https://a.example/cb", "C", null, "https://i");

    // Then
    assertThat(url).doesNotContain("state").contains("iss=https%3A%2F%2Fi");
  }

  @Test
  void should_carryIss_when_error() {
    // Given / When
    String url =
        Redirects.error(
            "https://a.example/cb", "access_denied", "The user declined", "S", "https://i");

    // Then
    assertThat(url)
        .isEqualTo(
            "https://a.example/cb?error=access_denied&error_description=The%20user%20declined"
                + "&state=S&iss=https%3A%2F%2Fi");
  }
}
