package com.reprise.session;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.reprise.common.entity.ClientStamped;
import com.reprise.common.entity.SyncableEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * One training session on one day.
 *
 * <p>{@code userId} and {@code routineId} are plain UUIDs rather than associations: nothing
 * traverses from a session to its owner, and a session outlives the routine it came from — an
 * association would buy a join and a lazy proxy for no reader.
 *
 * <p>{@code clientUpdatedAt} is declared here rather than on {@link SyncableEntity} because only
 * the three aggregate roots the client mutates offline carry that column — {@code routines}, {@code
 * workout_sessions} and, since V16, {@code places}. Mapping it on the superclass fails schema
 * validation at startup on the four syncable tables that lack it.
 *
 * <p>{@code performedOn} is a {@link LocalDate}: a session belongs to the day the user says it
 * does, in their own reckoning, and storing an instant would make that day depend on a timezone the
 * server does not know.
 */
@Entity
@Table(name = "workout_sessions")
@Getter
@Setter
public class WorkoutSession extends SyncableEntity implements ClientStamped {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "routine_id")
  private UUID routineId;

  @Column(name = "performed_on", nullable = false)
  private LocalDate performedOn;

  @Column(name = "place_id")
  private UUID placeId;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 20)
  private SessionStatus status;

  @Column(name = "started_at")
  private Instant startedAt;

  @Column(name = "completed_at")
  private Instant completedAt;

  @Column(name = "duration_seconds")
  private Integer durationSeconds;

  @Column(name = "perceived_effort")
  private Short perceivedEffort;

  @Column(name = "note")
  private String note;

  @Column(name = "client_updated_at")
  private Instant clientUpdatedAt;

  @Column(name = "client_stamp_version", insertable = false, updatable = false)
  private Integer clientStampVersion;

  @Column(name = "client_mutation_id", insertable = false, updatable = false)
  private UUID clientMutationId;
}
