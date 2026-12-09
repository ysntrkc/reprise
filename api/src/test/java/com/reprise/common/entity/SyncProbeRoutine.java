package com.reprise.common.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * Test-only mapping of a syncable aggregate root. Only {@code routines} and {@code
 * workout_sessions} carry {@code client_updated_at}, so the column is declared by the root entity
 * itself rather than by {@link SyncableEntity} — this probe pins that pattern for the real {@code
 * Routine} entity.
 */
@Entity
@Table(name = "routines")
class SyncProbeRoutine extends SyncableEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "name", nullable = false)
  private String name;

  @Column(name = "client_updated_at")
  private Instant clientUpdatedAt;

  void setOwnerId(UUID ownerId) {
    this.ownerId = ownerId;
  }

  void setName(String name) {
    this.name = name;
  }

  Instant getClientUpdatedAt() {
    return clientUpdatedAt;
  }

  void setClientUpdatedAt(Instant clientUpdatedAt) {
    this.clientUpdatedAt = clientUpdatedAt;
  }
}
