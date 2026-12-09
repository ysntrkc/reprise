package com.reprise.account;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Daily sweep of accounts whose deletion request is at least 30 days old. Each user is purged in
 * its own transaction, so one failure neither rolls back nor blocks the others; a failed user is
 * retried on the next run. Failures log the user id and the exception class only, because a message
 * can carry record values.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class AccountPurgeJob {

  private final UserRepository users;
  private final AccountPurgeService purgeService;
  private final Clock clock;

  @Scheduled(cron = "${app.account.purge-cron}", zone = "UTC")
  public void sweep() {
    Instant cutoff = clock.instant().minus(30, ChronoUnit.DAYS);
    for (UUID userId : users.findDueIds(cutoff)) {
      try {
        purgeService.purgeDueUser(userId, cutoff);
      } catch (RuntimeException failure) {
        log.error(
            "Account purge failed for user {} ({})", userId, failure.getClass().getSimpleName());
      }
    }
  }
}
