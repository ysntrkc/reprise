package com.reprise.security;

import java.util.Set;
import java.util.UUID;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import com.reprise.apitoken.ApiScope;
import com.reprise.apitoken.OAuthTokenInfo;

/** Authenticated API token with only its granted scopes as authorities. */
public class ApiTokenAuthentication extends AbstractAuthenticationToken {

  private final CurrentUser principal;
  private final UUID tokenId;
  private final Set<ApiScope> scopes;
  private final OAuthTokenInfo oauth;

  public ApiTokenAuthentication(
      CurrentUser principal, UUID tokenId, Set<ApiScope> scopes, OAuthTokenInfo oauth) {
    super(
        scopes.stream().map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope.wire())).toList());
    this.principal = principal;
    this.tokenId = tokenId;
    this.scopes = Set.copyOf(scopes);
    this.oauth = oauth;
    setAuthenticated(true);
  }

  @Override
  public CurrentUser getPrincipal() {
    return principal;
  }

  @Override
  public Object getCredentials() {
    return null;
  }

  public UUID tokenId() {
    return tokenId;
  }

  /** The OAuth token's description, or null when the credential is a personal API token. */
  public OAuthTokenInfo oauth() {
    return oauth;
  }

  public Set<ApiScope> scopes() {
    return scopes;
  }

  public boolean hasScope(ApiScope scope) {
    return scopes.contains(scope);
  }
}
