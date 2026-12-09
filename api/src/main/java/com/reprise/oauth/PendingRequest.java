package com.reprise.oauth;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.reprise.apitoken.ApiScope;

/**
 * An authorize request waiting for the signed-in user to approve or deny it. {@code boundUser} is
 * null until the first signed-in reader claims it; after that only that user can see or settle it.
 */
record PendingRequest(
    String id,
    VerifiedClient client,
    String state,
    String codeChallenge,
    String resource,
    Set<ApiScope> requested,
    List<String> unavailable,
    Instant expiresAt,
    UUID boundUser) {

  PendingRequest bindTo(UUID user) {
    return new PendingRequest(
        id, client, state, codeChallenge, resource, requested, unavailable, expiresAt, user);
  }

  PendingRequest withId(String newId) {
    return new PendingRequest(
        newId,
        client,
        state,
        codeChallenge,
        resource,
        requested,
        unavailable,
        expiresAt,
        boundUser);
  }
}
