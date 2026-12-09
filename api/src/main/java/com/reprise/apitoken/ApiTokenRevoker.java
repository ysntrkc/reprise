package com.reprise.apitoken;

import java.util.UUID;

/** Revokes an account's API tokens in the caller's transaction. */
public interface ApiTokenRevoker {
  void revokeAll(UUID userId);
}
