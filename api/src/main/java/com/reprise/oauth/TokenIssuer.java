package com.reprise.oauth;

import java.time.Clock;
import java.time.Instant;

import org.springframework.stereotype.Component;

import com.reprise.auth.TokenHasher;
import com.reprise.common.util.UuidV7;

import lombok.RequiredArgsConstructor;

/** Mints an access and a refresh token for a grant, storing only their digests. */
@Component
@RequiredArgsConstructor
class TokenIssuer {

  static final String ACCESS_PREFIX = "rpr_oat_";
  static final String REFRESH_PREFIX = "rpr_ort_";

  /** The raw values, shown to the client once. */
  record IssuedTokens(String accessToken, String refreshToken, long expiresInSeconds) {}

  private final OAuthTokenRepository tokens;
  private final OAuthProperties properties;
  private final Clock clock;

  IssuedTokens issue(OAuthGrant grant) {
    Instant now = clock.instant();
    String access = ACCESS_PREFIX + TokenHasher.newRawToken();
    String refresh = REFRESH_PREFIX + TokenHasher.newRawToken();
    tokens.save(row(grant, TokenKind.ACCESS, access, now.plus(properties.accessTtl())));
    tokens.save(row(grant, TokenKind.REFRESH, refresh, now.plus(properties.refreshTtl())));
    return new IssuedTokens(access, refresh, properties.accessTtl().toSeconds());
  }

  private static OAuthToken row(OAuthGrant grant, TokenKind kind, String raw, Instant expiresAt) {
    OAuthToken token = new OAuthToken();
    token.setId(UuidV7.generate());
    token.setGrantId(grant.getId());
    token.setKind(kind);
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setExpiresAt(expiresAt);
    return token;
  }
}
