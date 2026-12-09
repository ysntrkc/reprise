package com.reprise.oauth;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.stereotype.Component;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * Authorize requests awaiting consent, held in memory for ten minutes. A restart loses them, which
 * only means the assistant starts over. The first signed-in reader binds a request to themselves;
 * anyone else then sees nothing.
 */
@Component
class PendingRequests {

  static final Duration LIFETIME = Duration.ofMinutes(10);

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int ID_BYTES = 16;

  private final Clock clock;
  private final Cache<String, PendingRequest> cache;

  PendingRequests(Clock clock) {
    this.clock = clock;
    this.cache =
        Caffeine.newBuilder()
            .expireAfterWrite(LIFETIME)
            .maximumSize(1_000)
            .ticker(() -> TimeUnit.MILLISECONDS.toNanos(clock.millis()))
            .build();
  }

  String put(PendingRequest withoutId) {
    byte[] bytes = new byte[ID_BYTES];
    RANDOM.nextBytes(bytes);
    String id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    cache.put(id, withoutId.withId(id));
    return id;
  }

  /** Binds an unbound request to {@code user}; empty for another user or an unknown id. */
  Optional<PendingRequest> claim(String id, UUID user) {
    if (id == null) {
      return Optional.empty();
    }
    AtomicReference<PendingRequest> result = new AtomicReference<>();
    cache
        .asMap()
        .computeIfPresent(
            id,
            (key, current) -> {
              if (isExpired(current)) {
                return null;
              }
              if (current.boundUser() == null) {
                current = current.bindTo(user);
              }
              if (user.equals(current.boundUser())) {
                result.set(current);
              }
              return current;
            });
    return Optional.ofNullable(result.get());
  }

  /** Removes the request, only for the user it is bound to. */
  Optional<PendingRequest> consume(String id, UUID user) {
    if (id == null) {
      return Optional.empty();
    }
    AtomicReference<PendingRequest> result = new AtomicReference<>();
    cache
        .asMap()
        .computeIfPresent(
            id,
            (key, current) -> {
              if (isExpired(current)) {
                return null;
              }
              if (user.equals(current.boundUser())) {
                result.set(current);
                return null;
              }
              return current;
            });
    return Optional.ofNullable(result.get());
  }

  /** Drops every request already bound to the user, when their grants are revoked. */
  void forgetUser(UUID userId) {
    cache.asMap().values().removeIf(request -> userId.equals(request.boundUser()));
  }

  private boolean isExpired(PendingRequest request) {
    return !request.expiresAt().isAfter(clock.instant());
  }
}
