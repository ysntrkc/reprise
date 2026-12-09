package com.reprise.fixture;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * Mints a bearer token for an account that actually exists, which is the only kind of access token
 * this application issues.
 *
 * <p>An access token carries {@code users.credentials_changed_at} as a claim and the filter refuses
 * one that does not match the row, so a token minted for an invented id is refused — correctly, and
 * with the ordinary 401, which makes it an expensive thing for a test to do by accident. Several
 * integration tests used to authenticate as ids that had no row at all; this is the one place that
 * reads the stamp back, so the read cannot drift from the mint.
 *
 * <p>Deliberately reads through JDBC rather than through {@code UserRepository}: the caller has
 * usually just inserted the row with JDBC too, and a repository read would come back through a
 * persistence context the test does not control.
 */
public final class AccessTokens {

  private AccessTokens() {}

  /**
   * @throws org.springframework.dao.EmptyResultDataAccessException if no such row exists — which is
   *     the failure to want here: the alternative is a token the filter refuses and a test that
   *     fails several layers away from the missing insert
   */
  public static String forStoredUser(
      JdbcTemplate jdbc, JwtService jwtService, UUID userId, String email, Role role) {
    OffsetDateTime stamp =
        jdbc.queryForObject(
            "SELECT credentials_changed_at FROM users WHERE id = ?", OffsetDateTime.class, userId);
    return jwtService.issueAccessToken(
        userId, email, role, Objects.requireNonNull(stamp).toInstant());
  }
}
