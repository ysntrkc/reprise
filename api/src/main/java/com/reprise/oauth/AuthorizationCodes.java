package com.reprise.oauth;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.reprise.auth.TokenHasher;

/**
 * Single-use authorization codes, held in memory for sixty seconds and keyed by the SHA-256 of the
 * raw code. After redemption the grant a code produced is remembered for ten minutes, so a replayed
 * code can revoke what it created.
 */
@Component
class AuthorizationCodes {

  private final Cache<String, CodeGrant> codes;
  private final Cache<String, UUID> spent;

  AuthorizationCodes(Clock clock) {
    this.codes = cache(Duration.ofSeconds(60), clock);
    this.spent = cache(Duration.ofMinutes(10), clock);
  }

  private static <V> Cache<String, V> cache(Duration ttl, Clock clock) {
    return Caffeine.newBuilder()
        .expireAfterWrite(ttl)
        .maximumSize(10_000)
        .ticker(() -> TimeUnit.MILLISECONDS.toNanos(clock.millis()))
        .build();
  }

  String issue(CodeGrant grant) {
    String raw = TokenHasher.newRawToken();
    codes.put(TokenHasher.sha256Hex(raw), grant);
    return raw;
  }

  /** Removes and returns the grant; a second presentation finds nothing. */
  Optional<CodeGrant> redeem(String rawCode) {
    if (rawCode == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(codes.asMap().remove(TokenHasher.sha256Hex(rawCode)));
  }

  /** Drops every unredeemed code issued for the user, when their grants are revoked. */
  void forgetUser(UUID userId) {
    codes.asMap().values().removeIf(grant -> userId.equals(grant.userId()));
  }

  void markSpent(String rawCode, UUID grantId) {
    spent.put(TokenHasher.sha256Hex(rawCode), grantId);
  }

  Optional<UUID> spentGrant(String rawCode) {
    if (rawCode == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(spent.getIfPresent(TokenHasher.sha256Hex(rawCode)));
  }
}
