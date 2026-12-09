package com.reprise.routine;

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
 * One entry in a routine's exercise list.
 *
 * <p>{@code routineId} is a plain UUID and there is no {@code @OneToMany} on {@link Routine}: an
 * association with {@code orphanRemoval} issues a hard DELETE for a child dropped from the
 * collection, and BR-08 requires a tombstone the sync feed can propagate.
 *
 * <p>This entity carries {@code version} and {@code deletedAt} from {@link SyncableEntity}, which
 * makes it look independently addressable. It is not — there is no child endpoint and no child
 * If-Match, and the routine's own version guards the whole list.
 *
 * <p><b>The two columns are not equally idle.</b> {@code deletedAt} is written whenever a
 * replacement drops an entry and whenever the routine itself is deleted, and every {@code
 * RoutineExerciseRepository} lookup but one filters on it — the exception, {@code findByRoutineId},
 * is unfiltered precisely so a replacement can revive a tombstoned row, as its own javadoc says. So
 * the column is load-bearing today. Nothing reads a child's {@code version}, and the change feed
 * did not change that: a pushed mutation's unit is the aggregate, so {@code Mutation.baseVersion}
 * is the routine's own version and the only one there is — no child version is sent, compared or
 * returned. Hibernate maintains the column because {@link SyncableEntity} maps it, which costs
 * nothing, and it is kept rather than dropped for that reason alone.
 */
@Entity
@Table(name = "routine_exercises")
@Getter
@Setter
public class RoutineExercise extends SyncableEntity {

  @Column(name = "routine_id", nullable = false)
  private UUID routineId;

  @Column(name = "exercise_id")
  private UUID exerciseId;

  @Column(name = "custom_name", length = 160)
  private String customName;

  @Column(name = "order_index", nullable = false)
  private Short orderIndex;

  @Enumerated(EnumType.STRING)
  @Column(name = "kind", nullable = false, length = 20)
  private RoutineExerciseKind kind;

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

  @Column(name = "target_sets")
  private Short targetSets;

  @Column(name = "target_reps", length = 20)
  private String targetReps;

  @Column(name = "target_rest_seconds")
  private Short targetRestSeconds;

  @Column(name = "target_duration_seconds")
  private Integer targetDurationSeconds;

  /** A starting weight in kg: seeds a session only while the exercise has no history (spec D1). */
  @Column(name = "target_weight_kg", precision = 6, scale = 2)
  private BigDecimal targetWeightKg;

  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "target_set_reps", columnDefinition = "varchar(20)[]")
  private List<String> targetSetReps;

  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "target_set_weights_kg", columnDefinition = "numeric(6,2)[]")
  private List<BigDecimal> targetSetWeightsKg;

  @Column(name = "note")
  private String note;
}
