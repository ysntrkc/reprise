package com.reprise.measurement;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.reprise.measurement.dto.response.MeasurementExportRow;

interface BodyMeasurementRepository extends Repository<BodyMeasurement, UUID> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM body_measurements WHERE user_id = :userId", nativeQuery = true)
  int purgeForUser(@Param("userId") UUID userId);

  BodyMeasurement saveAndFlush(BodyMeasurement measurement);

  @Query(
      """
      SELECT b FROM BodyMeasurement b
      WHERE b.id = :id
        AND b.userId = :userId
        AND b.deletedAt IS NULL
      """)
  Optional<BodyMeasurement> findByIdAndUserId(@Param("id") UUID id, @Param("userId") UUID userId);

  @Query(
      """
      SELECT b FROM BodyMeasurement b
      WHERE b.userId = :userId
        AND b.deletedAt IS NULL
        AND b.measuredOn >= COALESCE(:from, b.measuredOn)
        AND b.measuredOn <= COALESCE(:to, b.measuredOn)
        AND (:hasAfter = false
             OR b.measuredOn < :afterDate
             OR (b.measuredOn = :afterDate AND b.id < :afterId))
      ORDER BY b.measuredOn DESC, b.id DESC
      """)
  List<BodyMeasurement> findPage(
      @Param("userId") UUID userId,
      @Param("from") LocalDate from,
      @Param("to") LocalDate to,
      @Param("hasAfter") boolean hasAfter,
      @Param("afterDate") LocalDate afterDate,
      @Param("afterId") UUID afterId,
      Pageable pageable);

  @Query(
      """
      SELECT b FROM BodyMeasurement b
      WHERE b.userId = :userId
        AND b.deletedAt IS NULL
        AND b.measuredOn >= COALESCE(:from, b.measuredOn)
        AND b.measuredOn <= COALESCE(:to, b.measuredOn)
      ORDER BY b.measuredOn ASC, b.id ASC
      """)
  List<BodyMeasurement> findSeries(
      @Param("userId") UUID userId, @Param("from") LocalDate from, @Param("to") LocalDate to);

  @Query(
      """
      SELECT new com.reprise.measurement.dto.response.MeasurementExportRow(
             b.measuredOn, b.weightKg, b.bodyFatPercent, b.waistCm, b.chestCm,
             b.hipCm, b.armCm, b.thighCm, b.neckCm, b.note)
      FROM BodyMeasurement b
      WHERE b.userId = :userId
        AND b.deletedAt IS NULL
        AND b.measuredOn >= COALESCE(:from, b.measuredOn)
        AND b.measuredOn <= COALESCE(:to, b.measuredOn)
      ORDER BY b.measuredOn ASC
      """)
  List<MeasurementExportRow> exportRows(
      @Param("userId") UUID userId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
