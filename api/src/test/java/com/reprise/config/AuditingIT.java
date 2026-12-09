package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * Proves the auditing wiring end to end against the real {@code users} table: the timestamps come
 * from the injected {@link Clock}, and the id the caller supplied survives the round trip.
 */
@Transactional
class AuditingIT extends AbstractIntegrationTest {

  static final Instant FROZEN = Instant.parse("2026-08-10T09:00:00Z");

  /**
   * Replaces the production {@code clock} bean in place. A {@code @TestConfiguration} contributing
   * a second {@code clock} bean cannot be used here: Spring Boot leaves bean-definition overriding
   * disabled, so the context fails to start with {@code BeanDefinitionOverrideException} before a
   * single test runs.
   */
  @TestBean(name = "clock")
  private Clock clock;

  static Clock clock() {
    return Clock.fixed(FROZEN, ZoneOffset.UTC);
  }

  @Autowired private EntityManager entityManager;

  @Test
  void should_populateTimestampsFromTheInjectedClock_when_entityIsPersisted() {
    // given
    UUID assigned = UuidV7.generate();
    AuditProbeUser probe = new AuditProbeUser();
    probe.setId(assigned);
    probe.setEmail("audit-probe@example.com");
    probe.setPasswordHash("not-a-real-hash");
    probe.setDisplayName("Audit Probe");

    // when
    entityManager.persist(probe);
    entityManager.flush();
    entityManager.clear();

    // then: re-read the row from the database — not the in-memory instance the test just set —
    // so the assertion proves what actually landed in the column, not what the test wrote.
    AuditProbeUser reloaded = entityManager.find(AuditProbeUser.class, assigned);
    assertThat(reloaded).isNotNull();
    assertThat(reloaded.getCreatedAt()).isEqualTo(FROZEN);
    assertThat(reloaded.getUpdatedAt()).isEqualTo(FROZEN);
  }

  @Test
  void should_keepTheClientAssignedId_when_entityIsPersisted() {
    // given
    UUID assigned = UuidV7.generate();
    AuditProbeUser probe = new AuditProbeUser();
    probe.setId(assigned);
    probe.setEmail("id-probe@example.com");
    probe.setPasswordHash("not-a-real-hash");
    probe.setDisplayName("Id Probe");

    // when
    entityManager.persist(probe);
    entityManager.flush();
    entityManager.clear();

    // then: the database never generates an id — a fresh read at the client-assigned key must
    // find the row, which a generated id (or a failed persist) would not.
    AuditProbeUser reloaded = entityManager.find(AuditProbeUser.class, assigned);
    assertThat(reloaded).isNotNull();
    assertThat(reloaded.getId()).isEqualTo(assigned);
  }
}
