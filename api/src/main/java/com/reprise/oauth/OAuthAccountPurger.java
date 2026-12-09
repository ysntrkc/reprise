package com.reprise.oauth;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class OAuthAccountPurger implements AccountPurger {

  private final OAuthPurgeRepository purge;

  /** Nothing else references the oauth tables, so only "before the users row" matters. */
  @Override
  public int order() {
    return 9;
  }

  @Override
  public int purgeUser(UUID userId) {
    int tokens = purge.deleteTokens(userId);
    log.info("userId={} table=oauth_tokens rowCount={}", userId, tokens);
    int scopes = purge.deleteScopes(userId);
    log.info("userId={} table=oauth_grant_scopes rowCount={}", userId, scopes);
    int grants = purge.deleteGrants(userId);
    log.info("userId={} table=oauth_grants rowCount={}", userId, grants);
    return tokens + scopes + grants;
  }
}
