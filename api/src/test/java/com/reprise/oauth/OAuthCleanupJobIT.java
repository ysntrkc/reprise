package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class OAuthCleanupJobIT extends AbstractIntegrationTest {

  private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private OAuthPurgeRepository purge;
  @Autowired private TransactionTemplate transactions;

  private UUID user;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  private void sweep() {
    sweepAfterDays(0);
  }

  private void sweepAfterDays(int days) {
    OAuthCleanupJob job =
        new OAuthCleanupJob(purge, Clock.fixed(NOW.plus(Duration.ofDays(days)), ZoneOffset.UTC));
    transactions.executeWithoutResult(status -> job.sweep());
  }

  private static Timestamp ago(int days) {
    return Timestamp.from(NOW.minus(Duration.ofDays(days)));
  }

  private UUID grant(Integer revokedDaysAgo, int createdDaysAgo) {
    if (user == null) {
      user = fixture.user().id();
    }
    UUID id = UuidV7.generate();
    jdbc.update(
        "insert into oauth_grants (id, user_id, client_id, client_name, redirect_uri, resource,"
            + " revoked_at, created_at) values (?, ?, 'https://c.example/m', 'C',"
            + " 'https://c.example/cb', 'https://r.example/mcp', ?, ?)",
        id,
        user,
        revokedDaysAgo == null ? null : ago(revokedDaysAgo),
        ago(createdDaysAgo));
    jdbc.update("insert into oauth_grant_scopes (grant_id, scope) values (?, 'sessions:read')", id);
    return id;
  }

  private UUID token(UUID grant, String kind, int expiredDaysAgo) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "insert into oauth_tokens (id, grant_id, kind, token_hash, expires_at) values (?, ?, ?,"
            + " ?, ?)",
        id,
        grant,
        kind,
        id.toString().replace("-", "") + id.toString().replace("-", ""),
        ago(expiredDaysAgo));
    return id;
  }

  private boolean tokenExists(UUID id) {
    return jdbc.queryForObject("select count(*) from oauth_tokens where id = ?", Integer.class, id)
        == 1;
  }

  private boolean grantExists(UUID id) {
    return jdbc.queryForObject("select count(*) from oauth_grants where id = ?", Integer.class, id)
        == 1;
  }

  private int scopes(UUID id) {
    return jdbc.queryForObject(
        "select count(*) from oauth_grant_scopes where grant_id = ?", Integer.class, id);
  }

  @Test
  void should_deleteOnlyAccessTokensExpiredOverSevenDays_when_swept() {
    // Given
    UUID g = grant(null, 5);
    UUID old = token(g, "ACCESS", 8);
    UUID recent = token(g, "ACCESS", 6);
    UUID refresh = token(g, "REFRESH", -20);

    // When
    sweep();

    // Then
    assertThat(tokenExists(old)).isFalse();
    assertThat(tokenExists(recent)).isTrue();
    assertThat(tokenExists(refresh)).isTrue();
  }

  @Test
  void should_deleteGrantWithScopesAndTokens_when_revokedOverThirtyDaysAgo() {
    // Given
    UUID stale = grant(31, 60);
    UUID staleToken = token(stale, "REFRESH", -5);
    UUID kept = grant(29, 60);
    UUID keptToken = token(kept, "REFRESH", -5);

    // When
    sweep();

    // Then
    assertThat(grantExists(stale)).isFalse();
    assertThat(tokenExists(staleToken)).isFalse();
    assertThat(scopes(stale)).isZero();
    assertThat(grantExists(kept)).isTrue();
    assertThat(tokenExists(keptToken)).isTrue();
    assertThat(scopes(kept)).isEqualTo(1);
  }

  @Test
  void should_deleteGrant_when_newestRefreshExpiredOverThirtyDaysAgo() {
    // Given
    UUID stale = grant(null, 90);
    token(stale, "REFRESH", 40);
    UUID newest = token(stale, "REFRESH", 31);

    // When
    sweep();

    // Then
    assertThat(grantExists(stale)).isFalse();
    assertThat(tokenExists(newest)).isFalse();
    assertThat(scopes(stale)).isZero();
  }

  @Test
  void should_keepGrantAndRefreshToken_when_refreshExpiredEightDaysAgoOverTwoSweeps() {
    // Given: a live grant whose only refresh token lapsed 8 days ago
    UUID g = grant(null, 90);
    UUID refresh = token(g, "REFRESH", 8);

    // When: swept on two consecutive days
    sweepAfterDays(0);
    sweepAfterDays(1);

    // Then: neither run removed the refresh token or, a day later, the grant
    assertThat(tokenExists(refresh)).isTrue();
    assertThat(grantExists(g)).isTrue();
  }

  @Test
  void should_keepRefreshExpiredEightDaysAgo_when_accessExpiredEightDaysAgoIsDeleted() {
    // Given
    UUID g = grant(null, 90);
    UUID access = token(g, "ACCESS", 8);
    UUID refresh = token(g, "REFRESH", 8);

    // When
    sweep();

    // Then
    assertThat(tokenExists(access)).isFalse();
    assertThat(tokenExists(refresh)).isTrue();
  }

  @Test
  void should_deleteRefreshOnlyWhenExpiredOverThirtyDays_when_grantIsAlsoStaleOrNot() {
    // Given: a revoked-recently grant keeps both refresh tokens' rows by age, not by grant
    UUID g = grant(1, 90);
    UUID recent = token(g, "REFRESH", 29);
    UUID old = token(g, "REFRESH", 31);

    // When
    sweep();

    // Then
    assertThat(tokenExists(recent)).isTrue();
    assertThat(tokenExists(old)).isFalse();
  }

  @Test
  void should_keepGrant_when_liveRefreshTokenAmongExpiredOnes() {
    // Given
    UUID g = grant(null, 90);
    token(g, "REFRESH", 40);
    UUID live = token(g, "REFRESH", -10);

    // When
    sweep();

    // Then
    assertThat(grantExists(g)).isTrue();
    assertThat(tokenExists(live)).isTrue();
  }

  @Test
  void should_sweepGrantWithoutTokensOnlyWhenOlderThanThirtyDays_when_swept() {
    // Given
    UUID fresh = grant(null, 1);
    UUID old = grant(null, 31);

    // When
    sweep();

    // Then
    assertThat(grantExists(fresh)).isTrue();
    assertThat(grantExists(old)).isFalse();
  }
}
