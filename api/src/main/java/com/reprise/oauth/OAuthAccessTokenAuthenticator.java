package com.reprise.oauth;

import java.util.Optional;

import com.reprise.apitoken.AuthenticatedToken;

/** Resolves an {@code rpr_oat_} bearer to the identity and scopes of its grant. */
public interface OAuthAccessTokenAuthenticator {
  Optional<AuthenticatedToken> authenticate(String raw);
}
