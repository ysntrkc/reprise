package com.reprise.apitoken;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.auth.TokenHasher;
import com.reprise.common.util.UuidV7;

class ApiTokenMappingIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private ApiTokenRepository tokens;
  @Autowired private Clock clock;
  @Autowired private TransactionTemplate transactions;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_storeOnlyTheDigestAndExactScopes_when_aTokenIsSaved() {
    // given
    UUID owner = fixture.user().id();
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    ApiToken token = new ApiToken();
    token.setId(UuidV7.generate());
    token.setUserId(owner);
    token.setName("Assistant");
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setTokenPrefix(raw.substring(9, 17));
    token.setScopes(Set.of(ApiScope.SESSIONS_READ, ApiScope.ANALYTICS_READ));
    token.setExpiresAt(clock.instant().plus(90, ChronoUnit.DAYS));

    // when
    tokens.saveAndFlush(token);

    // then
    assertThat(
            jdbc.queryForObject(
                    "select token_hash from api_tokens where id = ?", String.class, token.getId())
                .trim())
        .isEqualTo(TokenHasher.sha256Hex(raw))
        .isNotEqualTo(raw);
    assertThat(
            jdbc.queryForList(
                "select scope from api_token_scopes where token_id = ?",
                String.class,
                token.getId()))
        .containsExactlyInAnyOrder("sessions:read", "analytics:read");
    assertThat(tokens.findLiveByUserId(owner, clock.instant())).hasSize(1);
  }

  @Test
  void should_storePlacesReadWireValue_when_tokenIsSaved() {
    // given
    UUID owner = fixture.user().id();
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    ApiToken token = new ApiToken();
    token.setId(UuidV7.generate());
    token.setUserId(owner);
    token.setName("Assistant");
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setTokenPrefix(raw.substring(9, 17));
    token.setScopes(Set.of(ApiScope.PLACES_READ));
    token.setExpiresAt(clock.instant().plus(90, ChronoUnit.DAYS));

    // when
    tokens.saveAndFlush(token);

    // then
    assertThat(
            jdbc.queryForList(
                "select scope from api_token_scopes where token_id = ?",
                String.class,
                token.getId()))
        .containsExactly("places:read");
  }

  @Test
  void should_throttleTouch_when_calledWithinFiveMinutes() {
    // given
    UUID owner = fixture.user().id();
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    Instant initialUsedAt = now.minus(6, ChronoUnit.MINUTES);

    ApiToken token = new ApiToken();
    token.setId(UuidV7.generate());
    token.setUserId(owner);
    token.setName("Assistant");
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setTokenPrefix(raw.substring(9, 17));
    token.setScopes(Set.of(ApiScope.SESSIONS_READ));
    token.setExpiresAt(now.plus(90, ChronoUnit.DAYS));
    token.setLastUsedAt(initialUsedAt);
    tokens.saveAndFlush(token);

    Instant threshold1 = now.minus(5, ChronoUnit.MINUTES);

    // when
    int firstCall = tokens.touch(token.getId(), now, threshold1);

    Instant secondNow = now.plus(2, ChronoUnit.MINUTES);
    Instant threshold2 = secondNow.minus(5, ChronoUnit.MINUTES);
    int secondCall = tokens.touch(token.getId(), secondNow, threshold2);

    // then
    assertThat(firstCall).isEqualTo(1);
    assertThat(secondCall).isEqualTo(0);

    Timestamp storedLastUsed =
        jdbc.queryForObject(
            "select last_used_at from api_tokens where id = ?", Timestamp.class, token.getId());
    assertThat(storedLastUsed).isNotNull();
    assertThat(storedLastUsed).isEqualTo(Timestamp.from(now));
  }

  @Test
  void should_moveUpdatedAt_when_aTokenIsRevoked() {
    // given
    UUID owner = fixture.user().id();
    String raw = "rpr_live_" + TokenHasher.newRawToken();
    ApiToken token = new ApiToken();
    token.setId(UuidV7.generate());
    token.setUserId(owner);
    token.setName("Assistant");
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setTokenPrefix(raw.substring(9, 17));
    token.setScopes(Set.of(ApiScope.SESSIONS_READ));
    token.setExpiresAt(clock.instant().plus(90, ChronoUnit.DAYS));
    tokens.saveAndFlush(token);

    Instant seededUpdatedAt = clock.instant().minus(1, ChronoUnit.DAYS);
    jdbc.update(
        "update api_tokens set updated_at = ? where id = ?",
        Timestamp.from(seededUpdatedAt),
        token.getId());

    // when
    transactions.executeWithoutResult(
        status -> {
          tokens.revoke(token.getId(), owner, clock.instant());
        });

    // then
    Timestamp revokedAt =
        jdbc.queryForObject(
            "select revoked_at from api_tokens where id = ?", Timestamp.class, token.getId());
    Timestamp updatedAt =
        jdbc.queryForObject(
            "select updated_at from api_tokens where id = ?", Timestamp.class, token.getId());

    assertThat(revokedAt).isNotNull();
    assertThat(updatedAt).isNotNull();
    assertThat(updatedAt.toInstant()).isAfter(seededUpdatedAt);
  }
}
