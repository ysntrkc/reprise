package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The mapping half of the invite feature, which only a real PostgreSQL can answer: {@code
 * code_hash} is {@code char(64)} and {@code email} is {@code citext}, neither of which Hibernate
 * accepts as a plain {@code String} under {@code ddl-auto: validate}. Extends {@link
 * AbstractIntegrationTest} rather than using {@code @DataJpaTest} because that slice excludes
 * {@code JpaConfig}, so auditing would never run and {@code created_at NOT NULL} would fail.
 */
@Transactional
class InviteRepositoryIT extends AbstractIntegrationTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");

  @Autowired private InviteRepository repository;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Invite Probe");
    return id;
  }

  private Invite invite(UUID createdBy, String rawCode, String email) {
    Invite invite = new Invite();
    invite.setId(UuidV7.generate());
    invite.setCodeHash(TokenHasher.sha256Hex(rawCode));
    invite.setCreatedBy(createdBy);
    invite.setEmail(email);
    invite.setExpiresAt(NOW.plus(Duration.ofDays(7)));
    return invite;
  }

  private long countByEmail(String sql, String email) {
    Long count = jdbc.queryForObject(sql, Long.class, email);
    return count == null ? 0 : count;
  }

  @Test
  void should_persistAndFindByDigest_when_inviteIsStored() {
    // given: the raw code never reaches the database
    UUID admin = insertUser("invite-admin@example.com");
    repository.saveAndFlush(invite(admin, "raw-invite-code", null));

    // when
    var found = repository.findByCodeHash(TokenHasher.sha256Hex("raw-invite-code"));

    // then: a hex SHA-256 fills char(64) exactly, so nothing is padded or truncated
    assertThat(found).isPresent();
    assertThat(found.get().getCodeHash()).isEqualTo(TokenHasher.sha256Hex("raw-invite-code"));
    assertThat(found.get().getCodeHash()).hasSize(64);
    // and: BaseEntity auditing really fired — the whole reason this is not a @DataJpaTest
    assertThat(found.get().getCreatedAt()).isNotNull();
    assertThat(found.get().getUpdatedAt()).isNotNull();
  }

  @Test
  void should_findNothing_when_theCodeWasNeverIssued() {
    // given: a stored invite, so an empty result cannot simply be an empty table
    UUID admin = insertUser("invite-miss@example.com");
    repository.saveAndFlush(invite(admin, "issued", null));

    // when / then: the branch every registration with a wrong code takes
    assertThat(repository.findByCodeHash(TokenHasher.sha256Hex("never-issued"))).isEmpty();
  }

  @Test
  void should_matchTheBoundAddressIgnoringCase_when_theColumnIsCitext() {
    // given: stored with one casing
    UUID admin = insertUser("invite-citext@example.com");
    repository.saveAndFlush(invite(admin, "citext-probe", "Intended@Example.com"));

    // when / then: queried with another, the database folds case — but only because the
    // parameter is cast. pgjdbc binds a String as varchar, and PostgreSQL then resolves
    // `citext = varchar` through the implicit citext-to-text cast, which is a case-SENSITIVE
    // text comparison. This is why the repository carries no derived findByEmail and why
    // InviteService folds case itself when checking the binding.
    assertThat(
            countByEmail(
                "SELECT count(*) FROM invites WHERE email = CAST(? AS citext)",
                "intended@example.com"))
        .isOne();
    assertThat(countByEmail("SELECT count(*) FROM invites WHERE email = ?", "intended@example.com"))
        .isZero();

    // and: the value is stored verbatim, so the Java-side check compares real casings
    assertThat(repository.findByCodeHash(TokenHasher.sha256Hex("citext-probe")))
        .get()
        .extracting(Invite::getEmail)
        .isEqualTo("Intended@Example.com");
  }

  @Test
  void should_returnInvitesNewestFirst_when_listedForAnAdministrator() {
    // given: created_at set explicitly, because auditing would stamp both rows from the same
    // clock reading and leave the order undefined
    UUID admin = insertUser("invite-order@example.com");
    insertInvite(admin, "older", Instant.parse("2026-08-01T00:00:00Z"));
    insertInvite(admin, "newer", Instant.parse("2026-08-10T00:00:00Z"));

    // when / then
    assertThat(repository.findAllByOrderByCreatedAtDesc())
        .extracting(Invite::getCodeHash)
        .containsExactly(TokenHasher.sha256Hex("newer"), TokenHasher.sha256Hex("older"));
  }

  @Test
  void should_recordBothAcceptanceColumns_when_theInviteIsRedeemed() {
    // given
    UUID admin = insertUser("invite-issuer@example.com");
    UUID redeemer = insertUser("invite-redeemer@example.com");
    Invite invite = repository.saveAndFlush(invite(admin, "redeemed", null));

    // when
    invite.setAcceptedAt(NOW);
    invite.setAcceptedBy(redeemer);
    repository.saveAndFlush(invite);

    // then
    assertThat(
            jdbc.queryForObject(
                "SELECT accepted_by FROM invites WHERE id = ?", UUID.class, invite.getId()))
        .isEqualTo(redeemer);
  }

  @Test
  void should_rejectHalfAnAcceptance_when_onlyTheTimestampIsSet() {
    // given
    UUID admin = insertUser("invite-half@example.com");
    Invite invite = repository.saveAndFlush(invite(admin, "half-accepted", null));

    // when / then: chk_invites_acceptance is why markAccepted takes the user id — an invite is
    // either open or accepted by exactly one identified account, never half of either
    invite.setAcceptedAt(NOW);
    assertThatThrownBy(() -> repository.saveAndFlush(invite))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private void insertInvite(UUID createdBy, String rawCode, Instant createdAt) {
    OffsetDateTime stamp = createdAt.atOffset(ZoneOffset.UTC);
    jdbc.update(
        "INSERT INTO invites (id, code_hash, created_by, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        TokenHasher.sha256Hex(rawCode),
        createdBy,
        stamp,
        stamp);
  }
}
