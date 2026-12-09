package com.reprise.apitoken;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * API token summary returned when listing active tokens.
 *
 * <p>Never exposes the secret token or its hash. {@code tokenPrefix} contains the formatted display
 * prefix (e.g. {@code rpr_live_ab12cd34…}).
 */
record ApiTokenResponse(
    UUID id,
    String name,
    String tokenPrefix,
    List<ApiScope> scopes,
    Instant createdAt,
    Instant expiresAt,
    Instant lastUsedAt) {

  ApiTokenResponse {
    tokenPrefix = formatPrefix(tokenPrefix);
    scopes =
        scopes == null
            ? List.of()
            : scopes.stream().sorted(Comparator.comparing(ApiScope::wire)).toList();
  }

  static ApiTokenResponse from(ApiToken token) {
    return new ApiTokenResponse(
        token.getId(),
        token.getName(),
        token.getTokenPrefix(),
        token.getScopes() == null ? List.of() : token.getScopes().stream().toList(),
        token.getCreatedAt(),
        token.getExpiresAt(),
        token.getLastUsedAt());
  }

  static String formatPrefix(String tokenPrefix) {
    if (tokenPrefix == null) {
      return null;
    }
    String trimmed = tokenPrefix.trim();
    if (trimmed.startsWith("rpr_live_") || trimmed.startsWith("rpr_oat_")) {
      return trimmed;
    }
    return "rpr_live_" + trimmed + "…";
  }
}
