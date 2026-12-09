package com.reprise.oauth;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * Writes approximate last-use time in its own transaction, so a caught failure can never mark a
 * caller's transaction rollback-only.
 */
@Service
@RequiredArgsConstructor
class OAuthGrantToucher {
  private final OAuthGrantRepository grants;

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void touch(UUID grantId, Instant now) {
    grants.touch(grantId, now, now.minus(5, ChronoUnit.MINUTES));
  }
}
