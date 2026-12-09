package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.apitoken.ApiScope;
import com.reprise.apitoken.AuthenticatedToken;
import com.reprise.auth.TokenHasher;

@ExtendWith(MockitoExtension.class)
class AccessTokenAuthenticationTest {
  private static final String RESOURCE = "https://app.example/mcp";
  private static final String RAW = "rpr_oat_ABCDEFGHijklmnopqrstuvwxyz0123456789ABCDEFG";

  @Mock private OAuthTokenRepository tokens;
  @Mock private OAuthGrantRepository grants;
  @Mock private OAuthGrantToucher toucher;

  private final Clock clock = Clock.fixed(Instant.parse("2026-10-01T10:00:00Z"), ZoneOffset.UTC);
  private final UUID grantId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private AccessTokenAuthentication authentication;

  @BeforeEach
  void setUp() {
    OAuthProperties properties =
        new OAuthProperties(
            URI.create("https://app.example"),
            URI.create(RESOURCE),
            Duration.ofHours(1),
            Duration.ofDays(30),
            List.of(new OAuthProperties.Client("https://c.example/client.json", "C")));
    authentication = new AccessTokenAuthentication(tokens, grants, toucher, properties, clock);
  }

  private OAuthToken token(TokenKind kind, Instant expiresAt) {
    OAuthToken t = new OAuthToken();
    t.setGrantId(grantId);
    t.setKind(kind);
    t.setExpiresAt(expiresAt);
    given(tokens.findByTokenHash(TokenHasher.sha256Hex(RAW))).willReturn(Optional.of(t));
    return t;
  }

  private OAuthGrant grant(String resource) {
    OAuthGrant g = new OAuthGrant();
    g.setId(grantId);
    g.setUserId(userId);
    g.setClientName("ChatGPT");
    g.setResource(resource);
    g.setScopes(Set.of(ApiScope.SESSIONS_READ));
    given(grants.findById(grantId)).willReturn(Optional.of(g));
    return g;
  }

  private void assertRefused() {
    assertThat(authentication.authenticate(RAW)).isEmpty();
    verify(toucher, never()).touch(any(), any());
  }

  @Test
  void should_returnTokenWithPrefix_when_accessTokenIsLive() {
    // Given
    Instant expires = clock.instant().plusSeconds(60);
    token(TokenKind.ACCESS, expires);
    grant(RESOURCE);

    // When
    Optional<AuthenticatedToken> result = authentication.authenticate(RAW);

    // Then
    assertThat(result).isPresent();
    assertThat(result.get().tokenId()).isEqualTo(grantId);
    assertThat(result.get().oauth().tokenPrefix()).isEqualTo("rpr_oat_ABCDEFGH…");
    assertThat(result.get().oauth().clientName()).isEqualTo("ChatGPT");
    assertThat(result.get().oauth().expiresAt()).isEqualTo(expires);
  }

  @Test
  void should_touchGrant_when_accepted() {
    // Given
    token(TokenKind.ACCESS, clock.instant().plusSeconds(60));
    grant(RESOURCE);

    // When
    authentication.authenticate(RAW);

    // Then
    verify(toucher).touch(grantId, clock.instant());
  }

  @Test
  void should_stillReturnToken_when_touchThrows() {
    // Given
    token(TokenKind.ACCESS, clock.instant().plusSeconds(60));
    grant(RESOURCE);
    doThrow(new IllegalStateException("db down")).when(toucher).touch(any(), any());

    // When / Then
    assertThat(authentication.authenticate(RAW)).isPresent();
  }

  @Test
  void should_refuse_when_refreshKind() {
    // Given
    token(TokenKind.REFRESH, clock.instant().plusSeconds(60));

    // When / Then
    assertRefused();
  }

  @Test
  void should_refuse_when_expired() {
    // Given
    token(TokenKind.ACCESS, clock.instant());

    // When / Then
    assertRefused();
  }

  @Test
  void should_refuse_when_unknown() {
    // Given
    given(tokens.findByTokenHash(TokenHasher.sha256Hex(RAW))).willReturn(Optional.empty());

    // When / Then
    assertRefused();
  }

  @Test
  void should_refuse_when_grantMissing() {
    // Given
    token(TokenKind.ACCESS, clock.instant().plusSeconds(60));
    given(grants.findById(grantId)).willReturn(Optional.empty());

    // When / Then
    assertRefused();
  }

  @Test
  void should_refuse_when_grantRevoked() {
    // Given
    token(TokenKind.ACCESS, clock.instant().plusSeconds(60));
    grant(RESOURCE).setRevokedAt(clock.instant());

    // When / Then
    assertRefused();
  }

  @Test
  void should_refuse_when_resourceMismatch() {
    // Given
    token(TokenKind.ACCESS, clock.instant().plusSeconds(60));
    grant("https://other.example/mcp");

    // When / Then
    assertRefused();
  }
}
