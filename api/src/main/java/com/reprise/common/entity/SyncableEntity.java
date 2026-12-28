package com.reprise.common.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;

/**
 * The optimistic-locking version and soft-delete tombstone shared by tables that carry them.
 * Inheriting these mappings does not by itself enrol a table in the change feed. The six roots
 * written offline ({@code routines}, {@code workout_sessions}, {@code places}, {@code
 * symptom_entries}, {@code symptom_issues}, {@code body_measurements}) each declare their own
 * {@code client_updated_at}. The other four subclasses ({@code exercises}, {@code
 * routine_exercises}, {@code session_exercises}, {@code exercise_sets}) have no such column.
 * Mapping it here would fail schema validation for those four tables.
 */
@MappedSuperclass
public abstract class SyncableEntity extends BaseEntity {

  @Version
  @Column(name = "version", nullable = false)
  private Integer version;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  public Integer getVersion() {
    return version;
  }

  public Instant getDeletedAt() {
    return deletedAt;
  }

  public void setDeletedAt(Instant deletedAt) {
    this.deletedAt = deletedAt;
  }

  public boolean isDeleted() {
    return deletedAt != null;
  }
}
