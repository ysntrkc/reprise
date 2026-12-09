package com.reprise.oauth;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.apitoken.ApiScope;
import com.reprise.oauth.RefreshOutcome.Refused;
import com.reprise.oauth.TokenIssuer.IssuedTokens;
import com.reprise.oauth.dto.TokenResponse;

import lombok.RequiredArgsConstructor;

/**
 * The transactional half of a refresh. It is a separate bean from {@link TokenService} so the proxy
 * applies, and it never throws for a refusal: a thrown exception would roll back the revocation it
 * has just made. Lock order is fixed: the token row first, then its grant.
 */
@Component
@RequiredArgsConstructor
class RefreshRotation {

  private static final String OFFLINE_ACCESS = "offline_access";

  private final OAuthTokenRepository tokens;
  private final OAuthGrantRepository grants;
  private final TokenIssuer issuer;
  private final Clock clock;

  /** The presented values, already digested or parsed. */
  record Request(String tokenHash, String clientId, String resource, String scope) {}

  @Transactional
  RefreshOutcome rotate(Request request) {
    Instant now = clock.instant();
    Optional<OAuthToken> found = tokens.findByTokenHashForUpdate(request.tokenHash());
    if (found.isEmpty() || found.get().getKind() != TokenKind.REFRESH) {
      return Refused.invalidGrant("The refresh token is not valid");
    }
    OAuthToken token = found.get();
    Optional<OAuthGrant> lockedGrant = grants.findForUpdate(token.getGrantId());
    if (lockedGrant.isEmpty() || !lockedGrant.get().isLive()) {
      return Refused.invalidGrant("The refresh token is not valid");
    }
    OAuthGrant grant = lockedGrant.get();
    if (token.getSpentAt() != null) {
      return reuse(grant, now);
    }
    Optional<Refused> refusal = check(request, token, grant, now);
    if (refusal.isPresent()) {
      return refusal.get();
    }
    if (!withinGrant(request.scope(), grant)) {
      return new Refused("invalid_scope", "The scope exceeds what the user approved", 400);
    }
    if (tokens.markSpent(token.getId(), now) == 0) {
      return reuse(grant, now);
    }
    return issued(grant);
  }

  private Optional<Refused> check(
      Request request, OAuthToken token, OAuthGrant grant, Instant now) {
    if (!token.getExpiresAt().isAfter(now)) {
      return Optional.of(Refused.invalidGrant("The refresh token has expired"));
    }
    if (!grant.getClientId().equals(request.clientId())) {
      return Optional.of(Refused.invalidGrant("The refresh token was issued to another client"));
    }
    if (request.resource() != null && !request.resource().equals(grant.getResource())) {
      return Optional.of(new Refused("invalid_target", "The resource does not match", 400));
    }
    return Optional.empty();
  }

  /**
   * True when every requested scope is known and within the grant. {@code offline_access} and
   * blanks are ignored, as at authorize. The grant is never narrowed by a refresh: RFC 6749 section
   * 6 says the rotated token's scope equals the presented one's.
   */
  private static boolean withinGrant(String scope, OAuthGrant grant) {
    if (scope == null) {
      return true;
    }
    for (String wire : scope.trim().split("\\s+")) {
      if (wire.isEmpty() || OFFLINE_ACCESS.equals(wire)) {
        continue;
      }
      Optional<ApiScope> found = ApiScope.lookup(wire);
      if (found.isEmpty() || !grant.getScopes().contains(found.get())) {
        return false;
      }
    }
    return true;
  }

  /** Revokes through the locked, managed entity so no stale copy can overwrite it at flush. */
  private static RefreshOutcome reuse(OAuthGrant grant, Instant now) {
    grant.setRevokedAt(now);
    return Refused.invalidGrant("The refresh token has already been used");
  }

  private RefreshOutcome issued(OAuthGrant grant) {
    IssuedTokens fresh = issuer.issue(grant);
    return new RefreshOutcome.Issued(
        new TokenResponse(
            fresh.accessToken(),
            "Bearer",
            fresh.expiresInSeconds(),
            fresh.refreshToken(),
            TokenService.scopeString(grant.getScopes())));
  }
}
