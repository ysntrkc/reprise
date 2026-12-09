package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ClientRegistryTest {

  private static final String CHATGPT_ID = "https://chatgpt.com/oauth/client.json";
  private static final String CODE_ID = "https://claude.ai/oauth/claude-code-client-metadata";
  private static final String CHATGPT_REDIRECT =
      "https://chatgpt.com/connector_platform_oauth_redirect";

  private final AtomicInteger calls = new AtomicInteger();
  private final AtomicReference<Instant> now =
      new AtomicReference<>(Instant.parse("2026-10-01T00:00:00Z"));
  private final Clock clock =
      new Clock() {
        @Override
        public ZoneOffset getZone() {
          return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
          return this;
        }

        @Override
        public Instant instant() {
          return now.get();
        }
      };
  private ClientDocument chatgpt;
  private ClientDocument code;
  private boolean failing;
  private ClientRegistry registry;

  @BeforeEach
  void setUp() {
    chatgpt =
        new ClientDocument(
            CHATGPT_ID,
            List.of(CHATGPT_REDIRECT),
            "private_key_jwt",
            List.of("none", "private_key_jwt"),
            List.of("code"));
    code =
        new ClientDocument(
            CODE_ID,
            List.of("http://localhost/callback", "http://127.0.0.1/callback"),
            "none",
            null,
            List.of("code"));
    registry = new ClientRegistry(properties(), this::fetch, clock);
  }

  private ClientDocument fetch(String url) {
    calls.incrementAndGet();
    if (failing) {
      throw new UntrustedClientException("The assistant's client document could not be read");
    }
    return url.equals(CHATGPT_ID) ? chatgpt : code;
  }

  private static OAuthProperties properties() {
    return new OAuthProperties(
        URI.create("http://localhost:8080"),
        URI.create("http://localhost:8090/mcp"),
        Duration.ofHours(1),
        Duration.ofDays(30),
        List.of(
            new OAuthProperties.Client(CHATGPT_ID, "ChatGPT"),
            new OAuthProperties.Client(CODE_ID, "Claude Code")));
  }

  @Test
  void should_refuseWithoutFetching_when_clientIdNotAllowlisted() {
    // Given / When / Then
    assertThatThrownBy(() -> registry.verify("https://evil.example/c.json", CHATGPT_REDIRECT))
        .isInstanceOf(UntrustedClientException.class);
    assertThat(calls).hasValue(0);
  }

  @Test
  void should_verifyChatGpt_when_documentDeclaresTheRedirect() {
    // Given / When
    VerifiedClient client = registry.verify(CHATGPT_ID, CHATGPT_REDIRECT);

    // Then
    assertThat(client.name()).isEqualTo("ChatGPT");
    assertThat(client.clientHost()).isEqualTo("chatgpt.com");
    assertThat(client.redirectHost()).isEqualTo("chatgpt.com");
    assertThat(client.loopback()).isFalse();
  }

  @Test
  void should_verifyClaudeCodeLoopback_when_portVaries() {
    // Given / When
    VerifiedClient client = registry.verify(CODE_ID, "http://localhost:53682/callback");

    // Then
    assertThat(client.loopback()).isTrue();
    assertThat(client.redirectHost()).isEqualTo("localhost");
    assertThat(client.redirectUri()).isEqualTo("http://localhost:53682/callback");
  }

  @Test
  void should_refuse_when_documentClientIdDiffersFromUrl() {
    // Given
    chatgpt =
        new ClientDocument(
            "https://other.example/c.json", chatgpt.redirectUris(), "none", null, null);

    // When / Then
    assertThatThrownBy(() -> registry.verify(CHATGPT_ID, CHATGPT_REDIRECT))
        .isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_refuse_when_documentOffersNoNoneAuth() {
    // Given
    chatgpt =
        new ClientDocument(
            CHATGPT_ID,
            List.of(CHATGPT_REDIRECT),
            "private_key_jwt",
            List.of("private_key_jwt"),
            List.of("code"));

    // When / Then
    assertThatThrownBy(() -> registry.verify(CHATGPT_ID, CHATGPT_REDIRECT))
        .isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_refuse_when_responseTypesLackCode() {
    // Given
    chatgpt =
        new ClientDocument(CHATGPT_ID, List.of(CHATGPT_REDIRECT), "none", null, List.of("token"));

    // When / Then
    assertThatThrownBy(() -> registry.verify(CHATGPT_ID, CHATGPT_REDIRECT))
        .isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_accept_when_responseTypesAbsent() {
    // Given
    chatgpt = new ClientDocument(CHATGPT_ID, List.of(CHATGPT_REDIRECT), "none", null, null);

    // When / Then
    assertThat(registry.verify(CHATGPT_ID, CHATGPT_REDIRECT).clientId()).isEqualTo(CHATGPT_ID);
  }

  @Test
  void should_refuse_when_redirectNotDeclared() {
    // Given / When / Then
    assertThatThrownBy(() -> registry.verify(CHATGPT_ID, "https://chatgpt.com/other"))
        .isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_fetchOnce_when_verifiedTwiceWithinAnHour() {
    // Given
    registry.verify(CHATGPT_ID, CHATGPT_REDIRECT);

    // When
    now.set(now.get().plus(Duration.ofMinutes(59)));
    registry.verify(CHATGPT_ID, CHATGPT_REDIRECT);

    // Then
    assertThat(calls).hasValue(1);
  }

  @Test
  void should_refetch_when_anHourHasPassed() {
    // Given
    registry.verify(CHATGPT_ID, CHATGPT_REDIRECT);

    // When
    now.set(now.get().plus(Duration.ofMinutes(61)));
    registry.verify(CHATGPT_ID, CHATGPT_REDIRECT);

    // Then
    assertThat(calls).hasValue(2);
  }

  @Test
  void should_cacheAFailureForAMinute_when_fetchFails() {
    // Given
    failing = true;
    assertThatThrownBy(() -> registry.verify(CHATGPT_ID, CHATGPT_REDIRECT))
        .isInstanceOf(UntrustedClientException.class);

    // When
    now.set(now.get().plusSeconds(30));
    failing = false;

    // Then
    assertThatThrownBy(() -> registry.verify(CHATGPT_ID, CHATGPT_REDIRECT))
        .isInstanceOf(UntrustedClientException.class);
    assertThat(calls).hasValue(1);
    now.set(now.get().plusSeconds(31));
    assertThat(registry.verify(CHATGPT_ID, CHATGPT_REDIRECT).name()).isEqualTo("ChatGPT");
    assertThat(calls).hasValue(2);
  }
}
