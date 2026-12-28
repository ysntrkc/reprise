package com.reprise.measurement;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.reprise.common.entity.ClientStamped;
import com.reprise.common.entity.SyncableEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * One day's body measurements, written offline and synced like the other roots that carry a client
 * stamp (V35). The stamp columns live here rather than on {@link SyncableEntity} because only the
 * offline-mutated roots have them.
 */
@Entity
@Table(name = "body_measurements")
@Getter
@Setter
class BodyMeasurement extends SyncableEntity implements ClientStamped {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "measured_on", nullable = false)
  private LocalDate measuredOn;

  @Column(name = "weight_kg", precision = 5, scale = 2)
  private BigDecimal weightKg;

  @Column(name = "body_fat_percent", precision = 4, scale = 1)
  private BigDecimal bodyFatPercent;

  @Column(name = "waist_cm", precision = 5, scale = 1)
  private BigDecimal waistCm;

  @Column(name = "chest_cm", precision = 5, scale = 1)
  private BigDecimal chestCm;

  @Column(name = "hip_cm", precision = 5, scale = 1)
  private BigDecimal hipCm;

  @Column(name = "arm_cm", precision = 5, scale = 1)
  private BigDecimal armCm;

  @Column(name = "thigh_cm", precision = 5, scale = 1)
  private BigDecimal thighCm;

  @Column(name = "neck_cm", precision = 5, scale = 1)
  private BigDecimal neckCm;

  @Column(name = "note")
  private String note;

  @Column(name = "client_updated_at")
  private Instant clientUpdatedAt;

  @Column(name = "client_stamp_version", insertable = false, updatable = false)
  private Integer clientStampVersion;

  @Column(name = "client_mutation_id", insertable = false, updatable = false)
  private UUID clientMutationId;
}
