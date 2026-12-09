package com.reprise.oauth;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.apitoken.ApiScope;
import com.reprise.auth.TokenHasher;
import com.reprise.common.util.UuidV7;
import com.reprise.oauth.RefreshOutcome.Issued;
import com.reprise.oauth.RefreshOutcome.Refused;
import com.reprise.oauth.TokenIssuer.IssuedTokens;
import com.reprise.oauth.dto.TokenResponse;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

/**
 * The token endpoint's two grants. Redemption is one transaction; a refresh is deliberately not
 * (see {@link RefreshRotation}). Never logs a token, code or verifier.
 */
@Service
@RequiredArgsConstructor
class TokenService {

  private final OAuthProperties properties;
  private final AuthorizationCodes codes;
  private final GrantRevocation revocation;
  private final OAuthGrantRepository grants;
  private final TokenIssuer issuer;
  private final RefreshRotation rotation;
  private final UserRepository users;

  /**
   * The spent entry is written before the grant is persisted, so a replay during persistence finds
   * it; one arriving before this transaction commits still revokes nothing, which is accepted.
   */
  @Transactional
  TokenResponse redeem(Map<String, String> form) {
    String clientId = requireKnownClient(form);
    String rawCode = form.get("code");
    Optional<UUID> replayed = codes.spentGrant(rawCode);
    if (replayed.isPresent()) {
      revocation.revokeNow(replayed.get());
      throw OAuthTokenException.invalidGrant("The authorization code has already been used");
    }
    CodeGrant code =
        codes
            .redeem(rawCode)
            .orElseThrow(
                () -> OAuthTokenException.invalidGrant("The authorization code is invalid"));
    verify(code, form, clientId);
    requireNoPendingDeletion(code.userId());
    OAuthGrant grant = newGrant(code);
    codes.markSpent(rawCode, grant.getId());
    grants.save(grant);
    IssuedTokens fresh = issuer.issue(grant);
    return response(fresh, grant.getScopes());
  }

  /** Not transactional: the worker commits its own revocation, then this maps a refusal. */
  TokenResponse refresh(Map<String, String> form) {
    String clientId = requireKnownClient(form);
    String raw = form.get("refresh_token");
    if (raw == null || raw.isEmpty()) {
      throw OAuthTokenException.invalidGrant("The refresh token is missing");
    }
    String scope = form.get("scope");
    RefreshRotation.Request request =
        new RefreshRotation.Request(
            TokenHasher.sha256Hex(raw), clientId, form.get("resource"), scope);
    return switch (rotation.rotate(request)) {
      case Issued issued -> issued.response();
      case Refused refused ->
          throw new OAuthTokenException(refused.error(), refused.description(), refused.status());
    };
  }

  private String requireKnownClient(Map<String, String> form) {
    String clientId = form.get("client_id");
    if (clientId == null || properties.client(clientId).isEmpty()) {
      throw new OAuthTokenException("invalid_client", "Unknown client", 401);
    }
    return clientId;
  }

  private void verify(CodeGrant code, Map<String, String> form, String clientId) {
    if (!code.client().clientId().equals(clientId)
        || !code.client().redirectUri().equals(form.get("redirect_uri"))) {
      throw OAuthTokenException.invalidGrant("The code was issued for another client or redirect");
    }
    if (!Pkce.verifies(form.get("code_verifier"), code.codeChallenge())) {
      throw OAuthTokenException.invalidGrant("The code verifier does not match");
    }
    String resource = form.get("resource");
    if (resource != null && !resource.equals(code.resource())) {
      throw new OAuthTokenException("invalid_target", "The resource does not match", 400);
    }
  }

  private void requireNoPendingDeletion(UUID userId) {
    boolean pending =
        users.findById(userId).map(user -> user.getDeletionRequestedAt() != null).orElse(true);
    if (pending) {
      throw OAuthTokenException.invalidGrant("The authorization code is invalid");
    }
  }

  private OAuthGrant newGrant(CodeGrant code) {
    OAuthGrant grant = new OAuthGrant();
    grant.setId(UuidV7.generate());
    grant.setUserId(code.userId());
    grant.setClientId(code.client().clientId());
    grant.setClientName(code.client().name());
    grant.setRedirectUri(code.client().redirectUri());
    grant.setResource(code.resource());
    grant.setScopes(code.scopes());
    return grant;
  }

  private static TokenResponse response(IssuedTokens fresh, Set<ApiScope> scopes) {
    return new TokenResponse(
        fresh.accessToken(),
        "Bearer",
        fresh.expiresInSeconds(),
        fresh.refreshToken(),
        scopeString(scopes));
  }

  /** Wire names, sorted and space-joined. */
  static String scopeString(Set<ApiScope> scopes) {
    return scopes.stream().map(ApiScope::wire).sorted().collect(Collectors.joining(" "));
  }
}
