package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.apitoken.ApiScope;
import com.reprise.auth.TokenHasher;
import com.reprise.common.util.UuidV7;

class OAuthMappingIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private OAuthGrantRepository grants;
  @Autowired private OAuthTokenRepository tokens;
  @Autowired private Clock clock;
  @Autowired private TransactionTemplate transactions;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_writeEveryGrantColumnByName_when_aGrantIsSaved() {
    // given: four same-typed text columns, each with its own value
    OAuthGrant grant = newGrant();

    // when
    grants.saveAndFlush(grant);

    // then
    assertThat(column("oauth_grants", "client_id", grant.getId()))
        .isEqualTo("https://client.example/metadata.json");
    assertThat(column("oauth_grants", "client_name", grant.getId())).isEqualTo("Claude");
    assertThat(column("oauth_grants", "redirect_uri", grant.getId()))
        .isEqualTo("https://client.example/callback");
    assertThat(column("oauth_grants", "resource", grant.getId()))
        .isEqualTo("https://reprise.example/mcp");
    assertThat(
            jdbc.queryForList(
                "select scope from oauth_grant_scopes where grant_id = ?",
                String.class,
                grant.getId()))
        .containsExactlyInAnyOrder("sessions:read", "places:read");
    assertThat(grant.isLive()).isTrue();
  }

  @Test
  void should_writeEveryTokenColumnByName_when_aTokenIsSaved() {
    // given
    OAuthGrant grant = grants.saveAndFlush(newGrant());
    Instant expires = clock.instant().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
    Instant spent = clock.instant().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
    String hash = TokenHasher.sha256Hex("raw");
    OAuthToken token = new OAuthToken();
    token.setId(UuidV7.generate());
    token.setGrantId(grant.getId());
    token.setKind(TokenKind.REFRESH);
    token.setTokenHash(hash);
    token.setExpiresAt(expires);
    token.setSpentAt(spent);

    // when
    tokens.saveAndFlush(token);

    // then
    assertThat(column("oauth_tokens", "kind", token.getId())).isEqualTo("REFRESH");
    assertThat(column("oauth_tokens", "token_hash", token.getId()).trim()).isEqualTo(hash);
    assertThat(
            jdbc.queryForObject(
                "select expires_at from oauth_tokens where id = ?", Timestamp.class, token.getId()))
        .isEqualTo(Timestamp.from(expires));
    assertThat(
            jdbc.queryForObject(
                "select spent_at from oauth_tokens where id = ?", Timestamp.class, token.getId()))
        .isEqualTo(Timestamp.from(spent));
    assertThat(tokens.findByTokenHash(hash)).isPresent();
    Optional<OAuthToken> locked =
        transactions.execute(status -> tokens.findByTokenHashForUpdate(hash));
    assertThat(locked).isPresent();
  }

  @Test
  void should_refuseSymptomScope_when_insertedDirectly() {
    // given
    OAuthGrant grant = grants.saveAndFlush(newGrant());

    // when / then
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into oauth_grant_scopes (grant_id, scope) values (?, 'symptoms:read')",
                    grant.getId()))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_refuseUnknownKind_when_insertedDirectly() {
    // given
    OAuthGrant grant = grants.saveAndFlush(newGrant());

    // when / then
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into oauth_tokens (id, grant_id, kind, token_hash, expires_at)"
                        + " values (?, ?, 'OTHER', ?, now())",
                    UuidV7.generate(),
                    grant.getId(),
                    TokenHasher.sha256Hex("x")))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_markSpentOnce_when_markSpentIsCalledTwice() {
    // given
    OAuthGrant grant = grants.saveAndFlush(newGrant());
    OAuthToken token = new OAuthToken();
    token.setId(UuidV7.generate());
    token.setGrantId(grant.getId());
    token.setKind(TokenKind.REFRESH);
    token.setTokenHash(TokenHasher.sha256Hex("once"));
    token.setExpiresAt(clock.instant().plus(1, ChronoUnit.HOURS));
    tokens.saveAndFlush(token);

    // when
    int first = tokens.markSpent(token.getId(), clock.instant());
    int second = tokens.markSpent(token.getId(), clock.instant());

    // then
    assertThat(first).isEqualTo(1);
    assertThat(second).isZero();
  }

  @Test
  void should_writeTheRightTimestampByName_when_touchAndRevokeRun() {
    // given: two adjacent nullable timestamptz columns
    OAuthGrant touched = grants.saveAndFlush(newGrant());
    OAuthGrant revoked = grants.saveAndFlush(newGrant());
    Instant now = clock.instant();

    // when
    int touchRows = grants.touch(touched.getId(), now, now.minus(1, ChronoUnit.HOURS));
    int revokeRows = grants.revoke(revoked.getId(), now);

    // then
    assertThat(touchRows).isEqualTo(1);
    assertThat(revokeRows).isEqualTo(1);
    assertThat(timestamp("last_used_at", touched.getId())).isNotNull();
    assertThat(timestamp("revoked_at", touched.getId())).isNull();
    assertThat(timestamp("revoked_at", revoked.getId())).isNotNull();
    assertThat(timestamp("last_used_at", revoked.getId())).isNull();
  }

  private Timestamp timestamp(String column, UUID id) {
    return jdbc.queryForObject(
        "select " + column + " from oauth_grants where id = ?", Timestamp.class, id);
  }

  private OAuthGrant newGrant() {
    OAuthGrant grant = new OAuthGrant();
    grant.setId(UuidV7.generate());
    grant.setUserId(fixture.user().id());
    grant.setClientId("https://client.example/metadata.json");
    grant.setClientName("Claude");
    grant.setRedirectUri("https://client.example/callback");
    grant.setResource("https://reprise.example/mcp");
    grant.setScopes(Set.of(ApiScope.SESSIONS_READ, ApiScope.PLACES_READ));
    return grant;
  }

  private String column(String table, String column, UUID id) {
    return jdbc.queryForObject(
        "select " + column + "::text from " + table + " where id = ?", String.class, id);
  }
}
