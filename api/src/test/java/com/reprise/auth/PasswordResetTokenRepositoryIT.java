package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The retention half of {@link PasswordResetTokenRepository}. {@code markUsed} is driven by {@code
 * PasswordResetIT} against the endpoint that spends it; what is left to pin here is the sweep
 * predicate, which no request path exercises.
 */
@Transactional
class PasswordResetTokenRepositoryIT extends AbstractIntegrationTest {

  private static final Instant NOW = Instant.parse("2026-08-12T09:00:00Z");

  @Autowired private PasswordResetTokenRepository repository;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Reset Probe");
    return id;
  }

  private PasswordResetToken token(UUID userId, String raw, Instant expiresAt) {
    PasswordResetToken resetToken = new PasswordResetToken();
    resetToken.setId(UuidV7.generate());
    resetToken.setUserId(userId);
    resetToken.setTokenHash(TokenHasher.sha256Hex(raw));
    resetToken.setExpiresAt(expiresAt);
    return resetToken;
  }

  private boolean rowExists(String raw) {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM password_reset_tokens WHERE token_hash = ?",
            Integer.class,
            TokenHasher.sha256Hex(raw));
    return count != null && count > 0;
  }

  @Test
  void should_deleteToken_when_itExpiredBeforeTheCutoff() {
    // given: two spent offers, one behind the cutoff and one ahead of it
    UUID userId = insertUser("reset-sweep@example.com");
    PasswordResetToken old = token(userId, "long-dead", NOW.minus(Duration.ofDays(8)));
    PasswordResetToken recent = token(userId, "recently-dead", NOW.minus(Duration.ofDays(1)));
    repository.saveAndFlush(old);
    repository.saveAndFlush(recent);
    repository.markUsed(old.getId(), NOW.minus(Duration.ofDays(8)));
    repository.markUsed(recent.getId(), NOW.minus(Duration.ofDays(1)));

    // when: the cutoff a daily sweep computes from a seven-day retention
    int deleted = repository.deleteExpiredBefore(NOW.minus(Duration.ofDays(7)));

    // then
    assertThat(deleted).isOne();
    assertThat(rowExists("long-dead")).isFalse();
    assertThat(rowExists("recently-dead")).isTrue();
  }

  @Test
  void should_keepUnspentToken_when_itHasNotExpired() {
    // given: a live offer — somebody is holding the link this row backs, in a mailbox
    UUID userId = insertUser("reset-live@example.com");
    repository.saveAndFlush(token(userId, "in-flight", NOW.plus(Duration.ofMinutes(30))));

    // when: a sweep running while that offer is open
    int deleted = repository.deleteExpiredBefore(NOW);

    // then: deleting it would refuse a recovery that was never invalid
    assertThat(deleted).isZero();
    assertThat(rowExists("in-flight")).isTrue();
  }

  @Test
  void should_keepSpentToken_when_itHasNotExpired() {
    // given: an offer that was redeemed a minute ago. Being spent is not what makes a row
    // deletable here either — the predicate reads expiry and nothing else, so one rule covers
    // both tables and neither sweep has to reason about what a token was used for.
    UUID userId = insertUser("reset-spent@example.com");
    PasswordResetToken spent = token(userId, "just-redeemed", NOW.plus(Duration.ofMinutes(29)));
    repository.saveAndFlush(spent);
    repository.markUsed(spent.getId(), NOW.minus(Duration.ofMinutes(1)));

    // when
    int deleted = repository.deleteExpiredBefore(NOW);

    // then
    assertThat(deleted).isZero();
    assertThat(rowExists("just-redeemed")).isTrue();
  }
}
