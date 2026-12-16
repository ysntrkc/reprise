package com.reprise.routine;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.reprise.common.entity.ClientStamped;
import com.reprise.common.entity.SyncableEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * A reusable training template. Aggregate root: its exercises have no endpoint of their own and are
 * reached only through it, so one If-Match on this row guards the whole list.
 *
 * <p>{@code clientUpdatedAt} is declared here rather than on {@link SyncableEntity} because only
 * {@code routines}, {@code workout_sessions} and {@code places} have the column — see that class's
 * own javadoc.
 */
@Entity
@Table(name = "routines")
@Getter
@Setter
public class Routine extends SyncableEntity implements ClientStamped {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "name", nullable = false, length = 120)
  private String name;

  @Column(name = "description")
  private String description;

  @Column(name = "place_id")
  private UUID placeId;

  @Column(name = "is_archived", nullable = false)
  private boolean archived;

  /** The routine this one was copied from, for a duplicate and later for an accepted share. */
  @Column(name = "origin_routine_id")
  private UUID originRoutineId;

  @Column(name = "client_updated_at")
  private Instant clientUpdatedAt;

  @Column(name = "client_stamp_version", insertable = false, updatable = false)
  private Integer clientStampVersion;

  @Column(name = "client_mutation_id", insertable = false, updatable = false)
  private UUID clientMutationId;
}
