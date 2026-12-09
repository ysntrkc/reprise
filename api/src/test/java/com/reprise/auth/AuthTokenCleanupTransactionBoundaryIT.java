package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * That the two sweeps really are two transactions and not one.
 *
 * <p>The split is a lock-ordering requirement, not tidiness: {@code PasswordResetService.reset}
 * holds a {@code password_reset_tokens} row while it updates {@code refresh_tokens}, so a sweep
 * holding refresh rows while it waited for reset rows would run the two tables in the opposite
 * order and close a deadlock cycle. It is enforced by {@code @Transactional} sitting on each
 * repository method and <em>not</em> on {@link AuthTokenCleanupJob#sweep()} — an arrangement that
 * nothing else in the suite notices being undone. {@link AuthTokenCleanupIT} does not: with one
 * transaction wrapped around both deletes it still commits, still removes both rows, and still
 * passes. Only a failure <em>between</em> the two sweeps separates the arrangements, so this class
 * arranges one.
 *
 * <p>Checking for the annotation instead would prove nothing, and the global constraints say why:
 * {@code @Transactional} is silently ignored on a non-public method, so its presence is not its
 * effect. What is asserted here is the effect — the first sweep's rows are gone from the database
 * even though the second sweep blew up, which can only be true if the first one had already
 * committed on its own.
 *
 * <p>The mock costs this class an application context of its own. Deliberate, and the only bean
 * override in the auth suite; {@code application-test.yml} idles the pool at one connection so a
 * cached extra context is cheap.
 */
class AuthTokenCleanupTransactionBoundaryIT extends AbstractIntegrationTest {

  private static final String BOOM = "reset sweep failed";

  @Autowired private AuthTokenCleanupJob job;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private Clock clock;

  /** Replaced so the second sweep fails after the first has done its work. */
  @MockitoBean private PasswordResetTokenRepository resetTokenRepository;

  private UUID userId;

  @AfterEach
  void cleanUp() {
    if (userId != null) {
      jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", userId);
      jdbc.update("DELETE FROM users WHERE id = ?", userId);
    }
  }

  private void givenAnExpiredRefreshToken(String raw) {
    userId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        userId,
        "boundary-" + userId + "@example.com",
        "$2a$12$notarealhash",
        "Boundary Probe");
    jdbc.update(
        "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at) "
            + "VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        TokenHasher.sha256Hex(raw),
        UUID.randomUUID(),
        java.sql.Timestamp.from(clock.instant().minus(Duration.ofDays(400))));
  }

  private boolean survives(String raw) {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM refresh_tokens WHERE token_hash = ?",
            Integer.class,
            TokenHasher.sha256Hex(raw));
    return count != null && count == 1;
  }

  @Test
  void should_commitTheRefreshSweep_when_theResetSweepFails() {
    // given: a long-dead refresh row committed, and a reset sweep that will throw when reached
    givenAnExpiredRefreshToken("committed-before-the-failure");
    given(resetTokenRepository.deleteExpiredBefore(any()))
        .willThrow(new IllegalStateException(BOOM));

    // when: the failure lands after the refresh table has been swept and before the job returns
    assertThatThrownBy(job::sweep).isInstanceOf(IllegalStateException.class).hasMessage(BOOM);

    // then: gone, because that sweep committed in a transaction of its own. Move @Transactional
    // up onto sweep() — the documented deadlock regression — and this row comes back: the two
    // deletes would share one transaction, and the exception would roll it back.
    assertThat(survives("committed-before-the-failure")).isFalse();
  }
}
