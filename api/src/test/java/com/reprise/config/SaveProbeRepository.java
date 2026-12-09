package com.reprise.config;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Test-only repository over the probe mapping, so save() semantics can be pinned. */
interface SaveProbeRepository extends JpaRepository<AuditProbeUser, UUID> {

  /**
   * Counts only the probe's own rows. {@code count()} would count the whole {@code users} table,
   * which the shared Testcontainers instance fills with every row the non-{@code @Transactional}
   * test classes commit — see {@code AbstractIntegrationTest}.
   */
  long countByEmail(String email);
}
