package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The sweep against a real database, driven the way the scheduler drives it.
 *
 * <p><strong>Deliberately not {@code @Transactional}, and that is the entire point of the
 * class.</strong> {@code RefreshTokenRepositoryIT} and {@code PasswordResetTokenRepositoryIT} both
 * carry a class-level {@code @Transactional}, so {@code deleteExpiredBefore} joins the test's
 * transaction there and its own {@code @Transactional} never has to do anything — delete that
 * annotation and both classes stay green while production throws {@code
 * InvalidDataAccessApiUsageException} at 03:15, which the scheduler's default error handler logs
 * and suppresses. The observable symptom would be a retention job that simply never removes
 * anything: exactly the silence {@code SchedulingConfig} exists to guard against. Here there is no
 * ambient transaction, so the repository's own is the only one available and the rows are really
 * committed.
 *
 * <p>Rows are therefore really written and really removed. Everything this class creates is deleted
 * in {@link #cleanUp()}. The sweep itself is table-wide — it has no {@code user_id} term, which
 * {@link #should_sweepEveryAccount_when_theSweepRuns()} pins deliberately — but it cannot reach
 * another test's fixtures: the oldest token committed anywhere else in the suite is {@code
 * RefreshRotationIT}'s, one second past its expiry, which is thirty days short of the nearer of the
 * two cutoffs.
 */
class AuthTokenCleanupIT extends AbstractIntegrationTest {

  /**
   * Dead by the same margin in both tables, and the margin is the point: it is inside the refresh
   * window ({@code P30D}) and outside the reset one ({@code P7D}), so the two rows are the same age
   * and meet opposite fates. A job that swept both tables with either window alone fails here.
   */
  private static final Duration BETWEEN_THE_WINDOWS = Duration.ofDays(-10);

  @Autowired private AuthTokenCleanupJob job;
  @Autowired private JdbcTemplate jdbc;

  /** The context's own {@code Clock} — constraint 9, and the same instant {@code sweep()} reads. */
  @Autowired private Clock clock;

  private final List<UUID> accounts = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    accounts.forEach(
        id -> {
          jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", id);
          jdbc.update("DELETE FROM password_reset_tokens WHERE user_id = ?", id);
          jdbc.update("DELETE FROM users WHERE id = ?", id);
        });
    accounts.clear();
  }

  private UUID givenAnAccount() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        "sweep-" + id + "@example.com",
        "$2a$12$notarealhash",
        "Sweep Probe");
    accounts.add(id);
    return id;
  }

  private void givenRefreshToken(UUID owner, String raw, Duration fromNow) {
    jdbc.update(
        "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at) "
            + "VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        owner,
        TokenHasher.sha256Hex(raw),
        UUID.randomUUID(),
        java.sql.Timestamp.from(clock.instant().plus(fromNow)));
  }

  private void givenResetToken(UUID owner, String raw, Duration fromNow) {
    jdbc.update(
        "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at) "
            + "VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        owner,
        TokenHasher.sha256Hex(raw),
        java.sql.Timestamp.from(clock.instant().plus(fromNow)));
  }

  private boolean refreshTokenSurvives(String raw) {
    return rowCount("refresh_tokens", raw) == 1;
  }

  private boolean resetTokenSurvives(String raw) {
    return rowCount("password_reset_tokens", raw) == 1;
  }

  private int rowCount(String table, String raw) {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM " + table + " WHERE token_hash = ?",
            Integer.class,
            TokenHasher.sha256Hex(raw));
    return count == null ? 0 : count;
  }

  @Test
  void should_removeOnlyTokensPastTheirOwnTableWindow_when_theSweepRuns() {
    // given: each table gets a row long dead, a row ten days dead, and a row not dead at all.
    // Ten days is the discriminator — inside P30D, outside P7D — so the two middle rows are the
    // same age and must not share a fate. The reset table gets a fourth row one day dead, which
    // is the "inside its own window" case ten days no longer covers for it.
    UUID account = givenAnAccount();
    givenRefreshToken(account, "refresh-long-dead", Duration.ofDays(-400));
    givenRefreshToken(account, "refresh-between-the-windows", BETWEEN_THE_WINDOWS);
    givenRefreshToken(account, "refresh-live", Duration.ofDays(30));
    givenResetToken(account, "reset-long-dead", Duration.ofDays(-400));
    givenResetToken(account, "reset-between-the-windows", BETWEEN_THE_WINDOWS);
    givenResetToken(account, "reset-recently-dead", Duration.ofDays(-1));
    givenResetToken(account, "reset-live", Duration.ofMinutes(30));
    assertThat(refreshTokenSurvives("refresh-long-dead")).as("committed before the sweep").isTrue();
    assertThat(resetTokenSurvives("reset-long-dead")).as("committed before the sweep").isTrue();

    // when: called exactly as the scheduler calls it — no ambient transaction, no arguments
    job.sweep();

    // then: past its own window in both tables
    assertThat(refreshTokenSurvives("refresh-long-dead")).isFalse();
    assertThat(resetTokenSurvives("reset-long-dead")).isFalse();

    // and: the same age, opposite fates. Point either sweep at the other's window and one of
    // these two flips — which is what makes this pair evidence that the windows are separate
    // rather than a comment claiming they are.
    assertThat(refreshTokenSurvives("refresh-between-the-windows")).isTrue();
    assertThat(resetTokenSurvives("reset-between-the-windows")).isFalse();

    // and: nothing that still has time left on it is touched
    assertThat(resetTokenSurvives("reset-recently-dead")).isTrue();
    assertThat(refreshTokenSurvives("refresh-live")).isTrue();
    assertThat(resetTokenSurvives("reset-live")).isTrue();
  }

  @Test
  void should_sweepEveryAccount_when_theSweepRuns() {
    // given: two accounts, each holding a long-dead row, and one of them also holding a live
    // session. The predicate has no user_id term at all, so "whose row is it" must not enter
    // into it in either direction — the sweep may not skip an account and may not spare one.
    UUID first = givenAnAccount();
    UUID second = givenAnAccount();
    givenRefreshToken(first, "first-account-long-dead", Duration.ofDays(-400));
    givenRefreshToken(second, "second-account-long-dead", Duration.ofDays(-400));
    givenRefreshToken(second, "second-account-live", Duration.ofDays(30));

    // when
    job.sweep();

    // then: account-blind on the way out
    assertThat(refreshTokenSurvives("first-account-long-dead")).isFalse();
    assertThat(refreshTokenSurvives("second-account-long-dead")).isFalse();

    // and: still bounded by expiry, not by ownership
    assertThat(refreshTokenSurvives("second-account-live")).isTrue();
  }
}
