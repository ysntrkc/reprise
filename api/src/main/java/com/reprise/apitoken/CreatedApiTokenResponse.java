package com.reprise.apitoken;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Creation response for a personal API token.
 *
 * <p>The plain {@code token} credential is returned only in this response and is never stored or
 * returned again. {@code tokenPrefix} provides the display representation (e.g. {@code
 * rpr_live_ab12cd34…}) for UI identification.
 */
record CreatedApiTokenResponse(
    UUID id,
    String name,
    String token,
    String tokenPrefix,
    List<ApiScope> scopes,
    Instant createdAt,
    Instant expiresAt) {

  CreatedApiTokenResponse {
    tokenPrefix = formatPrefix(tokenPrefix);
    scopes =
        scopes == null
            ? List.of()
            : scopes.stream().sorted(Comparator.comparing(ApiScope::wire)).toList();
  }

  static CreatedApiTokenResponse from(CreatedToken created) {
    ApiToken row = created.row();
    return new CreatedApiTokenResponse(
        row.getId(),
        row.getName(),
        created.raw(),
        row.getTokenPrefix(),
        row.getScopes() == null ? List.of() : row.getScopes().stream().toList(),
        row.getCreatedAt(),
        row.getExpiresAt());
  }

  private static String formatPrefix(String tokenPrefix) {
    if (tokenPrefix == null) {
      return null;
    }
    String trimmed = tokenPrefix.trim();
    if (trimmed.startsWith("rpr_live_")) {
      return trimmed;
    }
    return "rpr_live_" + trimmed + "…";
  }
}
