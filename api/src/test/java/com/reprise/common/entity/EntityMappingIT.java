package com.reprise.common.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * Proves the mapped superclasses against the real schema under {@code ddl-auto: validate}. The
 * foundation's only production entity mapping is exercised by {@code AuditingIT}; these probes
 * cover the shapes every feature entity will take — a syncable child table (version and tombstone,
 * no client clock) and a syncable aggregate root (which declares {@code client_updated_at} itself).
 * If either mapping drifts from the schema, the whole context fails to start and every test in this
 * class reports the schema-validation error.
 */
@Transactional
class EntityMappingIT extends AbstractIntegrationTest {

  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID userId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        userId,
        email,
        "not-a-real-hash",
        "Probe User");
    return userId;
  }

  @Test
  void should_mapSyncableChildTable_when_tableCarriesNoClientClock() {
    // given: body_measurements has version and deleted_at but no client_updated_at
    UUID userId = insertUser("child-probe@example.com");
    UUID id = UuidV7.generate();
    SyncProbeMeasurement probe = new SyncProbeMeasurement();
    probe.setId(id);
    probe.setUserId(userId);
    probe.setMeasuredOn(LocalDate.of(2026, 8, 11));

    // when
    entityManager.persist(probe);
    entityManager.flush();
    entityManager.clear();

    // then: the row landed and Hibernate owns the version column
    SyncProbeMeasurement reloaded = entityManager.find(SyncProbeMeasurement.class, id);
    assertThat(reloaded).isNotNull();
    assertThat(reloaded.getVersion()).isZero();
    assertThat(reloaded.isDeleted()).isFalse();
  }

  @Test
  void should_mapClientClockOnTheRoot_when_aggregateRootDeclaresItItself() {
    // given: routines carries client_updated_at, declared by the root entity, not the superclass
    UUID ownerId = insertUser("root-probe@example.com");
    Instant clientClock = Instant.parse("2026-08-11T06:41:12Z");
    UUID id = UuidV7.generate();
    SyncProbeRoutine probe = new SyncProbeRoutine();
    probe.setId(id);
    probe.setOwnerId(ownerId);
    probe.setName("Probe Routine");
    probe.setClientUpdatedAt(clientClock);

    // when
    entityManager.persist(probe);
    entityManager.flush();
    entityManager.clear();

    // then
    SyncProbeRoutine reloaded = entityManager.find(SyncProbeRoutine.class, id);
    assertThat(reloaded).isNotNull();
    assertThat(reloaded.getClientUpdatedAt()).isEqualTo(clientClock);
  }

  @Test
  void should_treatLazyProxyAsEqualToLoadedInstance_when_idsMatch() {
    // given: a persisted row, a loaded instance, and an uninitialised proxy of the same row —
    // the shape every FetchType.LAZY association produces
    UUID userId = insertUser("proxy-probe@example.com");
    UUID id = UuidV7.generate();
    SyncProbeMeasurement probe = new SyncProbeMeasurement();
    probe.setId(id);
    probe.setUserId(userId);
    probe.setMeasuredOn(LocalDate.of(2026, 8, 12));
    entityManager.persist(probe);
    entityManager.flush();
    entityManager.clear();

    SyncProbeMeasurement loaded = entityManager.find(SyncProbeMeasurement.class, id);
    entityManager.detach(loaded);

    // when: getReference returns a generated proxy subclass, so getClass() never matches
    SyncProbeMeasurement reference = entityManager.getReference(SyncProbeMeasurement.class, id);
    assertThat(org.hibernate.Hibernate.isInitialized(reference)).isFalse();

    // then: identity is the row, not the runtime class — a getClass()-based equals answers
    // false here and silently breaks Set membership and contains() for lazy associations
    assertThat(loaded).isEqualTo(reference);
    assertThat(reference).isEqualTo(loaded);
    assertThat(loaded).hasSameHashCodeAs(reference);
  }
}
