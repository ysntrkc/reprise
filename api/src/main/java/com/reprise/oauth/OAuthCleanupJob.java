package com.reprise.oauth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * Retires OAuth rows nothing can act on any more: access tokens expired more than 7 days ago,
 * refresh tokens expired more than 30 days ago, and grants revoked more than 30 days ago or whose
 * newest refresh token lapsed more than 30 days ago. A live grant with a refresh token still inside
 * the window is never touched.
 *
 * <p>The invariant that keeps the grant rule stable across runs: a refresh token is deleted only
 * once it is past the same 30-day window the grant rule uses, so deleting tokens can never make a
 * younger grant look refresh-less. Statement order therefore does not matter for correctness;
 * tokens, then scopes, then grants is kept for foreign-key safety.
 *
 * @implNote {@code public} although the class is package-private, for the same reason as {@code
 *     AuthTokenCleanupJob}: a non-public method invites a later {@code @Transactional} that is
 *     silently ignored, and the single transaction here is load-bearing, because the child deletes
 *     must commit with the parent delete.
 */
@Component
@RequiredArgsConstructor
class OAuthCleanupJob {

  private static final Logger LOG = LoggerFactory.getLogger(OAuthCleanupJob.class);
  private static final Duration ACCESS_RETENTION = Duration.ofDays(7);
  private static final Duration GRANT_RETENTION = Duration.ofDays(30);

  private final OAuthPurgeRepository purge;
  private final Clock clock;

  /** Runs on the same daily schedule as the auth token sweep, in UTC. */
  @Scheduled(cron = "${app.auth.token-cleanup-cron}", zone = "UTC")
  @Transactional
  public void sweep() {
    Instant now = clock.instant();
    Instant grantCutoff = now.minus(GRANT_RETENTION);
    int tokens = purge.deleteTokensOfStaleGrants(grantCutoff, grantCutoff);
    int scopes = purge.deleteScopesOfStaleGrants(grantCutoff, grantCutoff);
    int grants = purge.deleteStaleGrants(grantCutoff, grantCutoff);
    int expired =
        purge.deleteTokensExpiredBefore("ACCESS", now.minus(ACCESS_RETENTION))
            + purge.deleteTokensExpiredBefore("REFRESH", grantCutoff);
    LOG.info(
        "OAuth sweep retired {} grant(s) with {} token(s) and {} scope row(s), and {} other"
            + " expired token(s)",
        grants,
        tokens,
        scopes,
        expired);
  }
}
