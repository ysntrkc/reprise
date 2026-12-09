package com.reprise.oauth;

import java.util.UUID;

/** Revokes every live OAuth grant of an account in the caller's transaction. */
public interface OAuthGrantRevoker {
  void revokeAll(UUID userId);
}
