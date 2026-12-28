package com.reprise.measurement;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.reprise.common.repository.ClientStampedRepository;
import com.reprise.measurement.dto.response.MeasurementExportRow;

interface BodyMeasurementRepository extends ClientStampedRepository<BodyMeasurement> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM body_measurements WHERE user_id = :userId", nativeQuery = true)
  int purgeForUser(@Param("userId") UUID userId);

  BodyMeasurement saveAndFlush(BodyMeasurement measurement);

  /**
   * Unscoped and tombstones included: the sync handler tells missing, foreign and deleted apart.
   */
  Optional<BodyMeasurement> findById(UUID id);

  /** An unstamped write's half of {@link #recordClientStamp}: the stamp no longer describes it. */
  @Modifying
  @Query(
      """
      UPDATE BodyMeasurement b SET b.clientStampVersion = NULL, b.clientMutationId = NULL
      WHERE b.id = :id
      """)
  int clearClientStamp(@Param("id") UUID id);

  /** The live row holding a date, if any — at most one, by {@code idx_measurements_user_date}. */
  @Query(
      """
      SELECT b FROM BodyMeasurement b
      WHERE b.userId = :userId
        AND b.measuredOn = :measuredOn
        AND b.deletedAt IS NULL
      """)
  Optional<BodyMeasurement> findLiveOnDate(
      @Param("userId") UUID userId, @Param("measuredOn") LocalDate measuredOn);

  /**
   * One page of the change feed for one user, tombstones included, strictly after the cursor
   * position and ordered by the key it encodes, as {@code PlaceRepository#findChangedForOwner}.
   */
  @Query(
      """
      SELECT b FROM BodyMeasurement b
      WHERE b.userId = :userId
        AND (b.updatedAt > :after OR (b.updatedAt = :after AND b.id > :afterId))
      ORDER BY b.updatedAt ASC, b.id ASC
      """)
  List<BodyMeasurement> findChangedForUser(
      @Param("userId") UUID userId,
      @Param("after") Instant after,
      @Param("afterId") UUID afterId,
      Limit limit);

  @Query(
      """
      SELECT min(b.deletedAt) FROM BodyMeasurement b
      WHERE b.userId = :userId AND b.deletedAt IS NOT NULL
      """)
  Optional<Instant> findOldestTombstone(@Param("userId") UUID userId);

  @Query("SELECT max(b.updatedAt) FROM BodyMeasurement b WHERE b.userId = :userId")
  Optional<Instant> findLatestChange(@Param("userId") UUID userId);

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
