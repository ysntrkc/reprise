package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

@Transactional
class RefreshTokenRepositoryIT extends AbstractIntegrationTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");

  /** The first argument of {@code pg_advisory_xact_lock} in each of the repository's two locks. */
  private static final long FAMILY_KEY_SPACE = 6274401;

  private static final long USER_KEY_SPACE = 6274402;

  @Autowired private RefreshTokenRepository repository;
  @Autowired private JdbcTemplate jdbc;
  @PersistenceContext private EntityManager entityManager;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Token Probe");
    return id;
  }

  private RefreshToken token(UUID userId, UUID familyId, String raw) {
    return token(userId, familyId, raw, NOW.plus(Duration.ofDays(30)));
  }

  private RefreshToken token(UUID userId, UUID familyId, String raw, Instant expiresAt) {
    RefreshToken refreshToken = new RefreshToken();
    refreshToken.setId(UuidV7.generate());
    refreshToken.setUserId(userId);
    refreshToken.setTokenHash(TokenHasher.sha256Hex(raw));
    refreshToken.setFamilyId(familyId);
    refreshToken.setExpiresAt(expiresAt);
    return refreshToken;
  }

  private boolean rowExists(String raw) {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM refresh_tokens WHERE token_hash = ?",
            Integer.class,
            TokenHasher.sha256Hex(raw));
    return count != null && count > 0;
  }

  /**
   * The advisory locks this connection is holding, as {@code classid:objid} pairs. The test's
   * transaction and the repository share one connection, so the locks the repository took are this
   * backend's — and being transaction-scoped they are released when the test rolls back.
   */
  private List<String> advisoryLocksHeld() {
    return jdbc.query(
        "SELECT classid, objid FROM pg_locks WHERE locktype = 'advisory' AND pid = pg_backend_pid()",
        (rs, row) -> rs.getLong("classid") + ":" + rs.getLong("objid"));
  }

  /** {@code objid} is an unsigned 32-bit oid, so a negative fold reads back above 2^31. */
  private static String key(long keySpace, UUID id) {
    return keySpace + ":" + Integer.toUnsignedLong(id.hashCode());
  }

  /**
   * Reads the row, not the entity. A bulk {@code @Modifying} update goes straight to the database
   * and never touches the persistence context, so an instance loaded earlier in this transaction
   * still reports {@code revokedAt == null} — and because the identity map wins, even a fresh
   * {@code findByTokenHash} hands that stale copy back. Asserting through JDBC is what makes these
   * tests evidence that the revocation actually landed.
   */
  private Instant revokedAtInDatabase(String raw) {
    OffsetDateTime revokedAt =
        jdbc.queryForObject(
            "SELECT revoked_at FROM refresh_tokens WHERE token_hash = ?",
            OffsetDateTime.class,
            TokenHasher.sha256Hex(raw));
    return revokedAt == null ? null : revokedAt.toInstant();
  }

  @Test
  void should_persistAndFindByDigest_when_tokenIsStored() {
    // given: the raw value never reaches the database
    UUID userId = insertUser("refresh-one@example.com");
    repository.saveAndFlush(token(userId, UUID.randomUUID(), "raw-token-value"));

    // when
    var found = repository.findByTokenHash(TokenHasher.sha256Hex("raw-token-value"));

    // then
    assertThat(found).isPresent();
    assertThat(found.get().getCreatedAt()).isNotNull();
    assertThat(found.get().getRevokedAt()).isNull();
  }

  @Test
  void should_findNothing_when_digestWasNeverIssued() {
    // given: a stored token, so an empty result cannot come from an empty table
    UUID userId = insertUser("refresh-miss@example.com");
    repository.saveAndFlush(token(userId, UUID.randomUUID(), "issued"));

    // when / then: the branch every request carrying an invalid token takes
    assertThat(repository.findByTokenHash(TokenHasher.sha256Hex("never-issued"))).isEmpty();
  }

  @Test
  void should_revokeEveryTokenInTheFamily_when_reuseIsDetected() {
    // given: three rotations of one login, plus an unrelated family that must survive
    UUID userId = insertUser("refresh-family@example.com");
    UUID family = UUID.randomUUID();
    UUID otherFamily = UUID.randomUUID();
    repository.saveAndFlush(token(userId, family, "gen-1"));
    repository.saveAndFlush(token(userId, family, "gen-2"));
    repository.saveAndFlush(token(userId, family, "gen-3"));
    repository.saveAndFlush(token(userId, otherFamily, "other-device"));

    // when
    int revoked = repository.revokeFamily(family, NOW);

    // then: theft of one generation invalidates the whole chain, and only that chain
    assertThat(revoked).isEqualTo(3);
    assertThat(revokedAtInDatabase("gen-1")).isEqualTo(NOW);
    assertThat(revokedAtInDatabase("gen-2")).isEqualTo(NOW);
    assertThat(revokedAtInDatabase("gen-3")).isEqualTo(NOW);
    assertThat(revokedAtInDatabase("other-device")).isNull();

    // and: the revocation is visible through the ORM read path too, which is what reuse
    // detection actually consumes — a stolen token must come back from the repository unusable.
    // The clear() is the point of the test, not scaffolding: without it the identity map serves
    // the copy loaded above and this assertion sees revokedAt == null on an already-revoked row.
    entityManager.clear();
    RefreshToken reread = repository.findByTokenHash(TokenHasher.sha256Hex("gen-2")).orElseThrow();
    assertThat(reread.getRevokedAt()).isEqualTo(NOW);
  }

  @Test
  void should_revokeOneGenerationAndReportIt_when_theTokenIsStillLive() {
    // given: two generations of one chain, of which only the newest is being spent
    UUID userId = insertUser("refresh-rotate@example.com");
    UUID family = UUID.randomUUID();
    RefreshToken spent = repository.saveAndFlush(token(userId, family, "gen-1"));
    repository.saveAndFlush(token(userId, family, "gen-2"));

    // when
    int revoked = repository.revokeGeneration(spent.getId(), NOW);

    // then: rotation ends one generation, not the chain
    assertThat(revoked).isOne();
    assertThat(revokedAtInDatabase("gen-1")).isEqualTo(NOW);
    assertThat(revokedAtInDatabase("gen-2")).isNull();
  }

  @Test
  void should_reportNothingRevoked_when_theGenerationWasAlreadySpent() {
    // given
    UUID userId = insertUser("refresh-spent@example.com");
    RefreshToken spent = repository.saveAndFlush(token(userId, UUID.randomUUID(), "once"));
    repository.revokeGeneration(spent.getId(), NOW);

    // when: the second caller for one generation — the shape a rotation race takes, where both
    // read a live token and both go on to spend it
    int revoked = repository.revokeGeneration(spent.getId(), NOW.plus(Duration.ofMinutes(5)));

    // then: zero is how the loser learns it lost, and the first revocation time survives
    assertThat(revoked).isZero();
    assertThat(revokedAtInDatabase("once")).isEqualTo(NOW);
  }

  @Test
  void should_revokeEveryFamilyForTheUser_when_passwordChanges() {
    // given: two devices, two families, plus another account that must be left alone
    UUID userId = insertUser("refresh-all@example.com");
    UUID bystanderId = insertUser("refresh-bystander@example.com");
    repository.saveAndFlush(token(userId, UUID.randomUUID(), "phone"));
    repository.saveAndFlush(token(userId, UUID.randomUUID(), "laptop"));
    repository.saveAndFlush(token(bystanderId, UUID.randomUUID(), "someone-else"));

    // when
    int revoked = repository.revokeAllForUser(userId, NOW);

    // then: every session of that account ends, and nobody else is logged out
    assertThat(revoked).isEqualTo(2);
    assertThat(revokedAtInDatabase("phone")).isEqualTo(NOW);
    assertThat(revokedAtInDatabase("laptop")).isEqualTo(NOW);
    assertThat(revokedAtInDatabase("someone-else")).isNull();
  }

  @Test
  void should_takeOneAdvisoryLockPerKeySpace_when_lockedByIdentity() {
    // given: the two ids a session's fate hangs on, and nothing else holding a lock here
    UUID userId = UuidV7.generate();
    UUID familyId = UUID.randomUUID();
    assertThat(advisoryLocksHeld()).isEmpty();

    // when: through the UUID overloads, which are `default` methods on a Spring Data interface
    // calling a @Query-bound one of the same name. Nothing in the framework promises that
    // combination works — the proxy could resolve the nested call against a target that has no
    // implementation, and the lock would silently never be taken — so it is asserted, not assumed.
    repository.lockUser(userId);
    repository.lockFamily(familyId);

    // then: two locks, in the two key spaces, on the two folded ids. This pins the derivation
    // that mutual exclusion between rotation, logout, recovery and a password change depends on:
    // every caller passes an id, one private fold turns it into a key, and a caller that folded
    // differently would stop excluding the others without failing anything.
    assertThat(advisoryLocksHeld())
        .containsExactlyInAnyOrder(key(USER_KEY_SPACE, userId), key(FAMILY_KEY_SPACE, familyId));
  }

  @Test
  void should_deleteToken_when_itExpiredBeforeTheCutoff() {
    // given: one generation whose own expiry is behind the cutoff and one ahead of it, both
    // revoked, so the only thing separating them is the column the sweep is allowed to read
    UUID userId = insertUser("refresh-sweep@example.com");
    UUID family = UUID.randomUUID();
    repository.saveAndFlush(token(userId, family, "long-dead", NOW.minus(Duration.ofDays(31))));
    repository.saveAndFlush(token(userId, family, "recently-dead", NOW.minus(Duration.ofDays(1))));
    repository.revokeFamily(family, NOW.minus(Duration.ofDays(40)));

    // when: the cutoff a daily sweep would compute from a thirty-day retention
    int deleted = repository.deleteExpiredBefore(NOW.minus(Duration.ofDays(30)));

    // then
    assertThat(deleted).isOne();
    assertThat(rowExists("long-dead")).isFalse();
    assertThat(rowExists("recently-dead")).isTrue();
  }

  @Test
  void should_keepRevokedToken_when_itHasNotExpired() {
    // given: the shape reuse detection runs on — one rotated (revoked) generation and the live
    // successor that replaced it. The revoked row is the only record that this digest was ever
    // ours; without it a replay is indistinguishable from a guess and the successor survives.
    UUID userId = insertUser("refresh-evidence@example.com");
    UUID family = UUID.randomUUID();
    repository.saveAndFlush(token(userId, family, "rotated-away"));
    repository.saveAndFlush(token(userId, family, "successor"));
    repository.revokeGeneration(
        repository.findByTokenHash(TokenHasher.sha256Hex("rotated-away")).orElseThrow().getId(),
        NOW);

    // when: a sweep whose cutoff is far in the future — nothing but the expiry column may spare
    // these rows, and revocation must not be a deletion trigger
    int deleted = repository.deleteExpiredBefore(NOW.plus(Duration.ofDays(1)));

    // then: being revoked is not being deletable. Deleting the evidence disables the detection.
    assertThat(deleted).isZero();
    assertThat(rowExists("rotated-away")).isTrue();
    assertThat(rowExists("successor")).isTrue();
  }

  @Test
  void should_notRevokeTwice_when_tokenIsAlreadyRevoked() {
    // given
    UUID userId = insertUser("refresh-idempotent@example.com");
    UUID family = UUID.randomUUID();
    repository.saveAndFlush(token(userId, family, "once"));
    repository.revokeFamily(family, NOW);

    // when: a second sweep must not move the timestamp of an already-revoked row
    int revoked = repository.revokeFamily(family, NOW.plus(Duration.ofMinutes(5)));

    // then: the original revocation time survives, so the audit trail stays truthful
    assertThat(revoked).isZero();
    assertThat(revokedAtInDatabase("once")).isEqualTo(NOW);
  }
}
