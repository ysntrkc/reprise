package com.reprise.common.entity;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * Test-only mapping of {@code body_measurements}. The production {@code BodyMeasurement} now proves
 * the complete table; this narrow probe remains because {@code EntityMappingIT} exercises the
 * mapped-superclass behaviour itself, including proxy equality, without depending on a feature
 * package's repository.
 */
@Entity
@Table(name = "body_measurements")
class SyncProbeMeasurement extends SyncableEntity {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "measured_on", nullable = false)
  private LocalDate measuredOn;

  void setUserId(UUID userId) {
    this.userId = userId;
  }

  void setMeasuredOn(LocalDate measuredOn) {
    this.measuredOn = measuredOn;
  }
}
