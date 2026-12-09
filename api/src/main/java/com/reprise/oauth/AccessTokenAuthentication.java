package com.reprise.oauth;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.reprise.apitoken.AuthenticatedToken;
import com.reprise.apitoken.OAuthTokenInfo;
import com.reprise.auth.TokenHasher;

import lombok.RequiredArgsConstructor;

/**
 * Accepts an OAuth access token wherever a personal API token is accepted. A token is refused when
 * unknown, not an access token, expired, or when its grant is revoked, missing or issued for a
 * different resource.
 */
@Component
@RequiredArgsConstructor
class AccessTokenAuthentication implements OAuthAccessTokenAuthenticator {
  private static final Logger LOG = LoggerFactory.getLogger(AccessTokenAuthentication.class);
  private static final String PREFIX = "rpr_oat_";
  private static final int PREFIX_SHOWN = 8;

  private final OAuthTokenRepository tokens;
  private final OAuthGrantRepository grants;
  private final OAuthGrantToucher toucher;
  private final OAuthProperties properties;
  private final Clock clock;

  @Override
  public Optional<AuthenticatedToken> authenticate(String raw) {
    if (raw == null || !raw.startsWith(PREFIX)) {
      return Optional.empty();
    }
    Instant now = clock.instant();
    Optional<OAuthToken> token =
        tokens
            .findByTokenHash(TokenHasher.sha256Hex(raw))
            .filter(t -> t.getKind() == TokenKind.ACCESS && t.getExpiresAt().isAfter(now));
    if (token.isEmpty()) {
      return Optional.empty();
    }
    Optional<OAuthGrant> grant =
        grants
            .findById(token.get().getGrantId())
            .filter(OAuthGrant::isLive)
            .filter(g -> g.getResource().equals(properties.resourceString()));
    if (grant.isEmpty()) {
      return Optional.empty();
    }
    OAuthGrant g = grant.get();
    touchQuietly(g.getId(), now);
    String shown = PREFIX + raw.substring(PREFIX.length(), PREFIX.length() + PREFIX_SHOWN) + "…";
    return Optional.of(
        new AuthenticatedToken(
            g.getId(),
            g.getUserId(),
            g.getScopes(),
            new OAuthTokenInfo(g.getClientName(), shown, token.get().getExpiresAt())));
  }

  /** Recording last use is approximate and must never deny a valid token. */
  private void touchQuietly(UUID grantId, Instant now) {
    try {
      toucher.touch(grantId, now);
    } catch (RuntimeException e) {
      LOG.warn("Failed to record last use for OAuth grant id={}: {}", grantId, e.getMessage());
    }
  }
}
