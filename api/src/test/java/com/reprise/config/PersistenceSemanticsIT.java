package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * Pins what {@code JpaRepository.save()} does to an entity with a client-assigned id. Without
 * {@code Persistable}, Spring Data sees the non-null id, decides the entity must already exist and
 * calls {@code merge()}: the caller's instance stays detached with {@code createdAt == null}, a
 * copy is returned, and later changes to the original are silently discarded. Every service will
 * write {@code repository.save(entity)} and then keep using {@code entity}, so the foundation has
 * to settle this once.
 */
@Transactional
class PersistenceSemanticsIT extends AbstractIntegrationTest {

  @Autowired private SaveProbeRepository repository;
  @Autowired private EntityManager entityManager;

  private static AuditProbeUser user(String email) {
    AuditProbeUser user = new AuditProbeUser();
    user.setId(UuidV7.generate());
    user.setEmail(email);
    user.setPasswordHash("not-a-real-hash");
    user.setDisplayName("Save Probe");
    return user;
  }

  @Test
  void should_persistThePassedInstance_when_savingWithClientAssignedId() {
    // given
    AuditProbeUser user = user("persist-probe@example.com");

    // when
    AuditProbeUser saved = repository.save(user);
    repository.flush();

    // then: save() must take the persist path — the caller's instance is the managed one,
    // and auditing populated it, so mapping it to a response DTO does not serialise nulls
    assertThat(saved).isSameAs(user);
    assertThat(entityManager.contains(user)).isTrue();
    assertThat(user.getCreatedAt()).isNotNull();
    assertThat(user.getUpdatedAt()).isNotNull();
  }

  @Test
  void should_updateInsteadOfInsert_when_savingAReloadedEntity() {
    // given: a row that already exists, reloaded into a fresh persistence context
    String email = "update-probe@example.com";
    AuditProbeUser user = user(email);
    UUID id = user.getId();
    repository.saveAndFlush(user);
    entityManager.clear();
    AuditProbeUser reloaded = repository.findById(id).orElseThrow();

    // when: the loaded instance is modified and saved again
    reloaded.setDisplayName("Renamed Probe");
    repository.saveAndFlush(reloaded);
    entityManager.clear();

    // then: one row, updated in place — a naive isNew implementation would try to
    // insert a second row here and die on the primary key instead.
    //
    // Counted by email and not with count(). This class is @Transactional and rolls its own
    // rows back, but the users table it probes is shared with the non-@Transactional test
    // classes, whose rows are committed and outlive them. A whole-table count was therefore
    // an assertion about the rest of the suite: it passed while the suite was small, then
    // failed at 17 once enough of those classes existed, in CI and never in isolation.
    AuditProbeUser again = repository.findById(id).orElseThrow();
    assertThat(again.getDisplayName()).isEqualTo("Renamed Probe");
    assertThat(repository.countByEmail(email)).isEqualTo(1);
  }
}
