package com.reprise.session;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.reprise.common.entity.SyncableEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * One exercise within a session, and the parent of its sets.
 *
 * <p>{@code sessionId} is a plain UUID and there is no {@code @OneToMany} on {@link
 * WorkoutSession}: an association with {@code orphanRemoval} issues a hard DELETE for a child
 * dropped from the collection, and the soft-delete design requires a tombstone the sync feed can
 * propagate.
 *
 * <p>{@code exerciseId} or {@code customName} — BR-01 requires at least one, and {@code
 * chk_session_exercises_identity} enforces it in the database. Both together are legal: a catalogue
 * reference with an overridden display name.
 *
 * <p>No {@code client_updated_at} here; see {@link WorkoutSession}.
 */
@Entity
@Table(name = "session_exercises")
@Getter
@Setter
public class SessionExercise extends SyncableEntity {

  @Column(name = "session_id", nullable = false)
  private UUID sessionId;

  @Column(name = "exercise_id")
  private UUID exerciseId;

  @Column(name = "custom_name", length = 160)
  private String customName;

  @Column(name = "order_index", nullable = false)
  private Short orderIndex;

  @Enumerated(EnumType.STRING)
  @Column(name = "kind", nullable = false, length = 20)
  private SessionExerciseKind kind;

  /**
   * Groups this entry with its neighbours: rows that are adjacent in {@code orderIndex} and share
   * this value are performed back to back, with one rest after the unit rather than one after each.
   *
   * <p>A {@code uuid} rather than a small ordinal because two devices working offline can each mint
   * the same ordinal for unrelated pairs, and the merge would silently join them into one group of
   * four. Client-generated, like every other id the offline client creates.
   *
   * <p>Parent-scoped: the value means nothing outside one parent's child list, which is also why it
   * carries no index — that list is already loaded in {@code orderIndex} order.
   */
  @Column(name = "superset_group")
  private UUID supersetGroup;

  /**
   * The movement carries no inherent external load, so {@code exercise_sets.weight_kg} on this
   * entry means <b>added</b> load — a dip belt, a vest — and not the total moved.
   *
   * <p>At the exercise level rather than the set level because it is a property of the movement as
   * configured, not of one set of it. {@code per_side} sits on the set for the opposite reason: it
   * genuinely can differ set to set.
   *
   * <p>Seeded from the catalogue's equipment value when an entry is composed and overridable
   * afterwards — the same movement is belted in one routine and bare in another.
   */
  @Column(name = "is_bodyweight", nullable = false)
  private boolean bodyweight;

  /**
   * What this session asked for, recorded when the session was composed and never read back from
   * the routine afterwards.
   *
   * <p>A routine is editable after the fact, so judging a logged session against the routine as it
   * stands today judges it against a reference that has moved — silently, because the arithmetic
   * still completes. A user who raises a routine's target from 8 to 10 would otherwise convert a
   * month of clean sessions into misses.
   *
   * <p>All targets are nullable and null means <b>unjudgeable, not missed</b>: a session logged
   * freehand carried no prescription, and nothing downstream may read that as a failure.
   *
   * <p>{@code targetReps} is a {@code Short} here where {@code routine_exercises.target_reps} is a
   * {@code varchar(20)} holding strings like {@code "8-12"} — a template versus what was asked for
   * on one day. Resolution happens once, at composition, through {@code SessionDraftFactory}'s
   * existing parse.
   */
  @Column(name = "target_sets")
  private Short targetSets;

  @Column(name = "target_reps")
  private Short targetReps;

  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "target_set_reps", columnDefinition = "varchar(20)[]")
  private List<String> targetSetReps;

  @Column(name = "target_weight_kg", precision = 6, scale = 2)
  private BigDecimal targetWeightKg;

  @Column(name = "target_duration_seconds")
  private Integer targetDurationSeconds;

  @Column(name = "target_rest_seconds")
  private Short targetRestSeconds;

  @Column(name = "note")
  private String note;
}
