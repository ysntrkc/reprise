package com.reprise.apitoken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.security.JwtService;

class ApiTokenOwnerIT extends AbstractIntegrationTest {
  @Autowired private JdbcTemplate jdbc;
  @Autowired private Clock clock;
  @Autowired private ApiTokenService service;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  private long stamp(UUID owner) {
    return JwtService.epochMicros(
        jdbc.queryForObject(
                "SELECT credentials_changed_at FROM users WHERE id = ?", Timestamp.class, owner)
            .toInstant());
  }

  @Test
  void should_hideAndPreserveAnotherUsersToken_when_listingAndRevoking() {
    // given
    UUID owner = fixture.user().id();
    UUID stranger = fixture.user().id();
    CreatedToken created =
        service.create(owner, stamp(owner), "Assistant", Set.of(ApiScope.SESSIONS_READ), 30);
    // when/then
    assertThat(service.list(stranger)).isEmpty();
    assertThat(service.list(owner)).extracting(ApiToken::getId).contains(created.row().getId());
    assertThatThrownBy(() -> service.revoke(stranger, created.row().getId()))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThat(
            jdbc.queryForObject(
                "select revoked_at from api_tokens where id = ?",
                Timestamp.class,
                created.row().getId()))
        .isNull();
    service.revoke(owner, created.row().getId());
    Timestamp revokedAt =
        jdbc.queryForObject(
            "select revoked_at from api_tokens where id = ?",
            Timestamp.class,
            created.row().getId());
    assertThat(revokedAt).isNotNull();
    service.revoke(owner, created.row().getId());
    Timestamp revokedAtSecond =
        jdbc.queryForObject(
            "select revoked_at from api_tokens where id = ?",
            Timestamp.class,
            created.row().getId());
    assertThat(revokedAtSecond).isEqualTo(revokedAt);
    assertThatThrownBy(() -> service.revoke(owner, UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_authenticateCreatedToken_untilExpiryBoundary() {
    // given
    UUID owner = fixture.user().id();
    CreatedToken created =
        service.create(owner, stamp(owner), "Assistant", Set.of(ApiScope.SESSIONS_READ), 1);
    // when/then
    assertThat(service.authenticate(created.raw()))
        .isPresent()
        .get()
        .extracting(AuthenticatedToken::userId)
        .isEqualTo(owner);
    jdbc.update(
        "update api_tokens set expires_at = ? where id = ?",
        Timestamp.from(clock.instant()),
        created.row().getId());
    assertThat(service.authenticate(created.raw())).isEmpty();
  }
}
