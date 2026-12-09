package com.reprise.auth;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.reprise.security.AuthProperties;

import lombok.RequiredArgsConstructor;

/**
 * Retires token rows that nothing can act on any more. Every credential this package issues is
 * written once and then either spent or left to lapse, and until this job existed neither outcome
 * removed anything: a revoked refresh generation and a redeemed reset offer both stayed for good.
 *
 * <p>What "retired" means is not "spent". Both sweeps key on {@code expires_at} alone, never on
 * {@code revoked_at} or {@code used_at}, and the two repository methods carry the argument —
 * briefly, a revoked refresh generation is the evidence reuse detection recognises, so deleting it
 * on revocation would trade an unbounded table for a disabled defence. The schema document used to
 * describe the opposite; it was corrected to describe this.
 *
 * <p>Both windows are measured from expiry rather than from creation or revocation, which is what
 * lets one predicate serve two floors: a row past its expiry can neither be exchanged for a session
 * nor sustain one, so no sweep can log anybody out or refuse a recovery that was still open.
 * Everything the windows then buy is forensic — how long after a credential dies its record is
 * still around to explain something.
 *
 * @implNote One statement per table and no batching, which at this scale is the proportionate
 *     answer rather than a compromise: the deployment has single-digit users, so a day's residue is
 *     single-digit rows and the whole sweep is two index-less scans of a table that never grows
 *     past a few hundred. Batching exists to stop a long statement pinning locks; there is no long
 *     statement here to stop. What the job does take care over is <em>which</em> transaction each
 *     statement runs in — see {@link RefreshTokenRepository#deleteExpiredBefore}, which is
 *     {@code @Transactional} in its own right precisely so that this method holds no transaction
 *     spanning both tables.
 * @implNote {@code public} although the class is package-private. {@code @Scheduled} would in fact
 *     drive a non-public method, but a package-private one invites a later {@code @Transactional}
 *     that would be silently ignored, and the transaction boundary this job depends on is a
 *     load-bearing detail rather than an incidental one.
 */
@Component
@RequiredArgsConstructor
class AuthTokenCleanupJob {

  private static final Logger LOG = LoggerFactory.getLogger(AuthTokenCleanupJob.class);

  private final RefreshTokenRepository refreshTokenRepository;
  private final PasswordResetTokenRepository resetTokenRepository;
  private final AuthProperties properties;
  private final Clock clock;

  /**
   * Runs daily, in UTC. Daily is right for both tables and neither wants its own cadence: a reset
   * offer lives thirty minutes and a refresh generation thirty days, so a day's delay is a rounding
   * error against either retention window and nothing here is urgent — an expired token is already
   * refused by the request path, so the rows this removes have been inert since long before the
   * sweep reaches them.
   *
   * <p>The zone is pinned rather than left to the host, and the mechanism is worth stating exactly
   * because it is what made the first version of the guard useless. An unpinned {@code zone} does
   * <em>not</em> make Spring substitute {@code TimeZone.getDefault()}: it builds the
   * single-argument {@code CronTrigger}, leaving {@code zoneId} null, and {@code nextExecution}
   * then falls back to <em>the trigger context's own clock</em>. In production that clock belongs
   * to {@code SimpleAsyncTaskScheduler} and is {@code Clock.systemDefaultZone()}, so an unpinned
   * "03:15" really is 03:15 of whatever {@code TZ} the container inherited — 00:15 UTC on the
   * {@code Europe/Istanbul} that {@code users.timezone} defaults to. But a test that hands the
   * trigger a UTC clock gets UTC out of the fallback too, and passes whether or not the pin is
   * there. {@code ScheduledJobsIT} therefore asks from two non-UTC ambient zones; deleting the
   * {@code zone} attribute below fails it.
   *
   * @implNote Not {@code @Transactional}, deliberately: each repository call opens and closes its
   *     own. A transaction here would span both tables and, holding {@code refresh_tokens} rows
   *     while it waited for {@code password_reset_tokens} rows, would run the two in the opposite
   *     order from {@code PasswordResetService.reset} — the one existing transaction that touches
   *     both. That inversion is a deadlock cycle; two transactions have no order to invert. The
   *     arrangement is load-bearing and nothing else in the suite notices it being undone, so
   *     {@code AuthTokenCleanupTransactionBoundaryIT} exists to fail when it is.
   * @implNote The two sweeps are deliberately <em>not</em> isolated from each other, though a
   *     failure in the first does skip the second. What isolation buys is one extra table swept on
   *     a day when exactly one statement failed — rare to begin with, since only a deadlock or a
   *     lock timeout hits one and not the other, and worth nearly nothing when it happens, because
   *     the skipped rows are already inert and the next night collects them. Against that, the
   *     obvious shape of it — catch, log, carry on — costs two things: it swallows the exception
   *     that makes a single-transaction regression observable, which is the entire mechanism of the
   *     guard named above, and it downgrades a throwable the scheduler logs at ERROR with a stack
   *     trace to a line this class chose to write. A catch-both-then-rethrow would avoid both of
   *     those, so the objection is to the shape rather than to isolation as such; it is simply not
   *     worth the branch for a benefit this small.
   */
  @Scheduled(cron = "${app.auth.token-cleanup-cron}", zone = "UTC")
  public void sweep() {
    Instant now = clock.instant();
    int refreshTokens =
        refreshTokenRepository.deleteExpiredBefore(now.minus(properties.refreshTokenRetention()));
    int resetTokens =
        resetTokenRepository.deleteExpiredBefore(now.minus(properties.resetTokenRetention()));
    // Logged even when both are zero, and that is the point of logging it at all: a cron that
    // stopped firing is otherwise indistinguishable from a cron with nothing to do. It is a
    // success signal only, and deliberately so — the two sweeps are not isolated from each
    // other, so a failure in the first skips the second and skips this line. That is not
    // silence: the scheduler's default error handler logs the throwable at ERROR, which is
    // louder than this. See the @implNote on why isolating them would be a downgrade.
    LOG.info(
        "Auth token sweep retired {} refresh token(s) and {} password-reset token(s)",
        refreshTokens,
        resetTokens);
  }
}
