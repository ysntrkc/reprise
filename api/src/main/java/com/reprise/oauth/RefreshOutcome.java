package com.reprise.oauth;

import com.reprise.oauth.dto.TokenResponse;

/**
 * What one refresh attempt came to. The worker returns a refusal instead of throwing so that its
 * transaction commits, which is what keeps a reuse revocation.
 */
sealed interface RefreshOutcome {

  record Issued(TokenResponse response) implements RefreshOutcome {}

  record Refused(String error, String description, int status) implements RefreshOutcome {
    static Refused invalidGrant(String description) {
      return new Refused("invalid_grant", description, 400);
    }
  }
}
