package com.reprise.apitoken;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/** Writes approximate last-use time independently of the authentication lookup. */
@Service
@RequiredArgsConstructor
class ApiTokenToucher {
  private final ApiTokenRepository tokens;

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void touch(UUID id, Instant now) {
    tokens.touch(id, now, now.minus(5, ChronoUnit.MINUTES));
  }
}
