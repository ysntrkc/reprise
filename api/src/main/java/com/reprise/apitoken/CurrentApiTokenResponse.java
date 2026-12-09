package com.reprise.apitoken;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The calling API token's own metadata, for a client that must discover its scopes.
 *
 * <p>Never exposes the secret token or its hash. {@code tokenPrefix} contains the formatted display
 * prefix, as in {@link ApiTokenResponse}. {@code writeToolsEnabled} is whether this server accepts
 * token writes now ({@code app.features.mcp-write-tools}); it can change without the token
 * changing, so a client that caches it must expect it to go stale.
 */
record CurrentApiTokenResponse(
    UUID id,
    String name,
    String tokenPrefix,
    List<ApiScope> scopes,
    Instant expiresAt,
    boolean writeToolsEnabled) {

  CurrentApiTokenResponse {
    tokenPrefix = ApiTokenResponse.formatPrefix(tokenPrefix);
    scopes =
        scopes == null
            ? List.of()
            : scopes.stream().sorted(Comparator.comparing(ApiScope::wire)).toList();
  }

  static CurrentApiTokenResponse from(ApiToken token, boolean writeToolsEnabled) {
    return new CurrentApiTokenResponse(
        token.getId(),
        token.getName(),
        token.getTokenPrefix(),
        token.getScopes() == null ? List.of() : token.getScopes().stream().toList(),
        token.getExpiresAt(),
        writeToolsEnabled);
  }
}
