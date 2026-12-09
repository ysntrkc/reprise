package com.reprise.session;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.reprise.common.entity.SyncableEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * One set: the leaf of the session aggregate.
 *
 * <p><b>Four of these columns are {@code smallint}s</b> — {@code set_index}, {@code reps}, {@code
 * rpm} and {@code rest_seconds} — though only {@code rpm} and {@code rest_seconds} sit adjacently
 * in the migration. {@code rir} was among them until V15 widened it to {@code numeric(3,1)}; it and
 * {@code rpe} are now the table's two numeric effort columns. {@code ddl-auto: validate} checks
 * that each named column exists with a compatible type, not that the right field points at it, so
 * swapping two of their {@code @Column} names — adjacent or not — passes validation and every
 * assertion made through this entity — the setter writes the wrong column and the getter reads it
 * back from that same wrong column. {@code SessionMappingIT} reads all four by name through {@code
 * jdbc}, which is the only thing that catches it.
 *
 * <p>{@code reps} and {@code repsLabel} are independent and both optional: {@code reps} is the
 * number {@code TOP_SET_WEIGHT}, {@code TOTAL_VOLUME} and {@code EST_ONE_REP_MAX} read (a null
 * value keeps a set eligible for {@code TOP_SET_WEIGHT} and drops it from the other two); {@code
 * repsLabel} is the display string for a set like {@code 8/leg} that has no single number and is
 * never parsed by any metric (sub-project 9, ruling R4). {@code perSide} doubles a set's
 * contribution inside {@code TotalVolumeMetric} and nowhere else (ruling R3) — a lifter who pressed
 * the 40s recognises 40, and doubling it for {@code TOP_SET_WEIGHT} would report 80 for a set
 * entered as 40.
 *
 * <p>{@code weightKg} and {@code distanceKm} are {@link BigDecimal} rather than {@code double}:
 * {@code numeric(6,2)} and {@code numeric(6,3)} are exact, and a load that reads back as 29.000001
 * is a defect in a training log.
 */
@Entity
@Table(name = "exercise_sets")
@Getter
@Setter
public class ExerciseSet extends SyncableEntity {

  @Column(name = "session_exercise_id", nullable = false)
  private UUID sessionExerciseId;

  @Column(name = "set_index", nullable = false)
  private Short setIndex;

  @Enumerated(EnumType.STRING)
  @Column(name = "set_type", nullable = false, length = 20)
  private SetType setType;

  @Column(name = "reps")
  private Short reps;

  @Column(name = "reps_label", length = 20)
  private String repsLabel;

  @Column(name = "weight_kg", precision = 6, scale = 2)
  private BigDecimal weightKg;

  @Column(name = "per_side", nullable = false)
  private boolean perSide;

  @Column(name = "duration_seconds")
  private Integer durationSeconds;

  @Column(name = "distance_km", precision = 6, scale = 3)
  private BigDecimal distanceKm;

  @Column(name = "rpm")
  private Short rpm;

  /**
   * Reps left in the tank. {@code numeric(3,1)} rather than a whole number because half-point
   * ratings are standard on this scale and on RPE; V15's own comment carries why the two columns
   * must agree on precision. A set carries this or {@code rpe}, never both — {@code
   * chk_sets_effort_scale} enforces it.
   */
  @Column(name = "rir", precision = 3, scale = 1)
  private BigDecimal rir;

  /**
   * The same judgement as {@link #rir}, read from the other end of the scale — RPE 8 is RIR 2. Kept
   * in its own column because a set is never rewritten into the other scale: switching the
   * profile's preference changes what new sets ask for and nothing else, so a history that mixes
   * the two is the normal case and must stay readable as it was written.
   *
   * <p>Bounded 6–10 by {@code chk_sets_rpe}, deliberately not {@link #rir}'s 0–10. RIR has a real
   * zero — a set taken to failure — where RPE's floor is a convention about which sets are worth
   * rating at all. {@code chk_sets_effort_scale} refuses a row carrying both.
   */
  @Column(name = "rpe", precision = 3, scale = 1)
  private BigDecimal rpe;

  @Column(name = "rest_seconds")
  private Short restSeconds;

  @Column(name = "is_completed", nullable = false)
  private boolean completed;

  @Column(name = "note", length = 255)
  private String note;
}
