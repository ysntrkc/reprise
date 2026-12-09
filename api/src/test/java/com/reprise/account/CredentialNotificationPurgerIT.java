package com.reprise.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

@Transactional
class CredentialNotificationPurgerIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  // Every row this class seeds is removed on both sides, as the rest of the suite does: a later IT
  // that clears exercises would otherwise trip over another user's routine or session left here.
  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Autowired private TransactionTemplate transactions;
  @Autowired private List<AccountPurger> purgers;

  @Test
  void should_removeAcceptedAndIssuedInvites_when_otherUserMustRemain() {
    // Given A and B accepted each other's invitations, while B has an unrelated invitation.
    UUID userA = fixture.user().id();
    UUID userB = fixture.user().id();
    insertInvite(userA, userB);
    insertInvite(userB, userA);
    insertInvite(userB, null);

    // When A's authentication records are purged in a transaction.
    transactions.executeWithoutResult(tx -> purger(8).purgeUser(userA));

    // Then both references to A are gone; B and B's independent invitation remain.
    assertThat(
            count(
                "SELECT count(*) FROM invites WHERE created_by = ? OR accepted_by = ?",
                userA,
                userA))
        .isZero();
    assertThat(count("SELECT count(*) FROM invites WHERE created_by = ?", userB)).isOne();
    assertThat(count("SELECT count(*) FROM users WHERE id = ?", userB)).isOne();
  }

  @Test
  void should_deleteTokenScopesBeforeTokens_when_purgingCredentials() {
    // Given A and B each have notifications, credentials, and an API token with a scope.
    UUID userA = fixture.user().id();
    UUID userB = fixture.user().id();
    seedOwnedRows(userA);
    seedOwnedRows(userB);
    insertInvite(userA, userB);
    insertInvite(userB, userA);
    insertInvite(userB, null);

    // When notification and authentication stages purge A, then retry.
    int deleted =
        transactions.execute(tx -> purger(7).purgeUser(userA) + purger(8).purgeUser(userA));
    int retried =
        transactions.execute(tx -> purger(7).purgeUser(userA) + purger(8).purgeUser(userA));

    // Then children were removed before their FK parent, and B's rows are untouched.
    assertThat(deleted).isEqualTo(8);
    assertThat(retried).isZero();
    for (String table :
        List.of(
            "reminders",
            "push_subscriptions",
            "refresh_tokens",
            "password_reset_tokens",
            "api_tokens")) {
      assertThat(count("SELECT count(*) FROM " + table + " WHERE user_id = ?", userA)).isZero();
      assertThat(count("SELECT count(*) FROM " + table + " WHERE user_id = ?", userB)).isOne();
    }
    assertThat(countScopes(userA)).isZero();
    assertThat(countScopes(userB)).isOne();
    assertThat(
            count(
                "SELECT count(*) FROM invites WHERE created_by = ? OR accepted_by = ?",
                userA,
                userA))
        .isZero();
    assertThat(count("SELECT count(*) FROM invites WHERE created_by = ?", userB)).isOne();
    assertThat(count("SELECT count(*) FROM users WHERE id = ?", userB)).isOne();
  }

  private AccountPurger purger(int order) {
    return purgers.stream().filter(purger -> purger.order() == order).findFirst().orElseThrow();
  }

  private void seedOwnedRows(UUID userId) {
    jdbc.update(
        "INSERT INTO reminders (id, user_id, days_of_week, time_of_day, timezone) "
            + "VALUES (?, ?, '{1,3}'::smallint[], '09:00', 'UTC')",
        UuidV7.generate(),
        userId);
    jdbc.update(
        "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh_key, auth_key) "
            + "VALUES (?, ?, ?, 'key', 'auth')",
        UuidV7.generate(),
        userId,
        "https://push.example.com/" + UuidV7.generate());
    jdbc.update(
        "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at) "
            + "VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        hash(),
        UuidV7.generate(),
        Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")));
    jdbc.update(
        "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at) "
            + "VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        hash(),
        Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")));
    UUID tokenId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO api_tokens (id, user_id, name, token_hash, token_prefix) "
            + "VALUES (?, ?, 'Test token', ?, '12345678')",
        tokenId,
        userId,
        hash());
    jdbc.update(
        "INSERT INTO api_token_scopes (token_id, scope) VALUES (?, 'sessions:read')", tokenId);
  }

  private void insertInvite(UUID creator, UUID acceptor) {
    jdbc.update(
        "INSERT INTO invites (id, code_hash, created_by, accepted_by, accepted_at) "
            + "VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        hash(),
        creator,
        acceptor,
        acceptor == null ? null : Timestamp.from(Instant.parse("2026-09-01T00:00:00Z")));
  }

  private String hash() {
    String value = UuidV7.generate().toString().replace("-", "");
    return value + value;
  }

  private int countScopes(UUID userId) {
    return count(
        "SELECT count(*) FROM api_token_scopes s "
            + "JOIN api_tokens t ON t.id = s.token_id WHERE t.user_id = ?",
        userId);
  }

  private int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }
}
