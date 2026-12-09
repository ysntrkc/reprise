package com.reprise.apitoken;

import java.util.Optional;

/** Looks up a presented API token without exposing its stored digest to security. */
public interface ApiTokenAuthenticator {
  Optional<AuthenticatedToken> authenticate(String raw);
}
