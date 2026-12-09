package com.reprise.apitoken;

import java.util.Set;
import java.util.UUID;

/**
 * Identity and scopes established by a live API token or OAuth access token. {@code oauth} is null
 * for a personal token; for an OAuth token {@code tokenId} is the grant id.
 */
public record AuthenticatedToken(
    UUID tokenId, UUID userId, Set<ApiScope> scopes, OAuthTokenInfo oauth) {
  public AuthenticatedToken {
    scopes = Set.copyOf(scopes);
  }

  public AuthenticatedToken(UUID tokenId, UUID userId, Set<ApiScope> scopes) {
    this(tokenId, userId, scopes, null);
  }
}
