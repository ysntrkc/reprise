package com.reprise.exercise;

import java.util.ArrayList;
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
 * One exercise, global or user-owned.
 *
 * <p>{@code ownerId} is what separates the two: null means a global catalogue row, imported from
 * free-exercise-db or wger, non-null means a row its owner may edit. Two tables would force a UNION
 * on every query and split the foreign keys from {@code routine_exercises} and {@code
 * session_exercises} in two.
 *
 * <p>{@code ownerId} is a plain {@code UUID} rather than a {@code @ManyToOne}: nothing traverses
 * from an exercise to its owner, so an association would buy a join and a lazy-loading proxy for no
 * reader.
 *
 * <p>The sync columns come from {@link SyncableEntity} and are meaningful only for user-owned rows.
 * Do not add {@code client_updated_at} — that column exists on {@code routines} and {@code
 * workout_sessions} only, and mapping it here would fail schema validation at startup.
 */
@Entity
@Table(name = "exercises")
@Getter
@Setter
public class Exercise extends SyncableEntity {

  @Column(name = "owner_id")
  private UUID ownerId;

  @Column(name = "external_id", length = 120)
  private String externalId;

  @Column(name = "name", nullable = false, length = 160)
  private String name;

  /**
   * The search column. Never client-supplied and never set by hand — every write derives it through
   * {@code NameNormalizer.normalize}, so the value a query folds and the value the row holds are
   * produced by one piece of code.
   */
  @Column(name = "name_normalized", nullable = false, length = 160)
  private String nameNormalized;

  @Column(name = "force", length = 20)
  private String force;

  @Column(name = "level", length = 20)
  private String level;

  @Column(name = "mechanic", length = 20)
  private String mechanic;

  @Column(name = "equipment", length = 40)
  private String equipment;

  @Column(name = "category", length = 30)
  private String category;

  @Enumerated(EnumType.STRING)
  @Column(name = "default_kind", nullable = false, length = 20)
  private ExerciseKind defaultKind = ExerciseKind.STRENGTH;

  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "primary_muscles", nullable = false, columnDefinition = "text[]")
  private List<String> primaryMuscles = new ArrayList<>();

  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "secondary_muscles", nullable = false, columnDefinition = "text[]")
  private List<String> secondaryMuscles = new ArrayList<>();

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "instructions", columnDefinition = "jsonb")
  private List<String> instructions;

  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "image_paths", nullable = false, columnDefinition = "text[]")
  private List<String> imagePaths = new ArrayList<>();

  @Enumerated(EnumType.STRING)
  @Column(name = "source", nullable = false, length = 30)
  private ExerciseSource source;

  /**
   * {@code CC-BY-SA-3.0}, {@code CC-BY-SA-4.0} or {@code CC0-1.0}; null unless a feed licenses the
   * row.
   */
  @Column(name = "license_code", length = 20)
  private String licenseCode;

  /** Upstream credit, never invented; null when upstream names nobody. */
  @Column(name = "license_author", columnDefinition = "text")
  private String licenseAuthor;

  @Column(name = "source_url", length = 200)
  private String sourceUrl;
}
