package com.reprise.symptom;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.reprise.common.repository.ClientStampedRepository;

interface SymptomEntryRepository extends ClientStampedRepository<SymptomEntry> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM symptom_entries WHERE user_id = :userId", nativeQuery = true)
  int purgeForUser(@Param("userId") UUID userId);

  SymptomEntry saveAndFlush(SymptomEntry entry);

  Optional<SymptomEntry> findByIdAndUserId(UUID id, UUID userId);

  /**
   * Who owns {@code id}, without loading an encrypted column: empty when no row has that id, {@code
   * true} when the caller owns it (tombstoned or not), {@code false} when another user does. The
   * sync handler's pre-write refusal needs NOT_FOUND and FORBIDDEN apart, as {@code
   * RoutineSyncHandler} has them; this answer never reaches a client beyond that distinction.
   */
  @Query("SELECT (e.userId = :userId) FROM SymptomEntry e WHERE e.id = :id")
  Optional<Boolean> ownerMatches(@Param("userId") UUID userId, @Param("id") UUID id);

  List<SymptomEntry> findAllByUserIdAndIdIn(UUID userId, Collection<UUID> ids);

  @Query(
      "SELECT min(e.deletedAt) FROM SymptomEntry e"
          + " WHERE e.userId = :userId AND e.deletedAt IS NOT NULL")
  Optional<Instant> findOldestTombstone(@Param("userId") UUID userId);

  @Query("SELECT max(e.updatedAt) FROM SymptomEntry e WHERE e.userId = :userId")
  Optional<Instant> findLatestChange(@Param("userId") UUID userId);

  @Query(
      """
      SELECT e.id FROM SymptomEntry e
      WHERE e.userId = :userId
        AND (e.updatedAt > :after OR (e.updatedAt = :after AND e.id > :afterId))
      ORDER BY e.updatedAt ASC, e.id ASC
      """)
  List<UUID> findChangedIdsForUser(
      @Param("userId") UUID userId,
      @Param("after") Instant after,
      @Param("afterId") UUID afterId,
      Limit limit);

  @Query(
      value =
          """
          SELECT * FROM symptom_entries e WHERE e.user_id = :userId
            AND e.deleted_at IS NULL
            AND (CAST(:from AS date) IS NULL OR e.occurred_on >= CAST(:from AS date))
            AND (CAST(:to AS date) IS NULL OR e.occurred_on <= CAST(:to AS date))
          ORDER BY e.occurred_on, e.id
          """,
      nativeQuery = true)
  List<SymptomEntry> findExportEntries(
      @Param("userId") UUID userId, @Param("from") LocalDate from, @Param("to") LocalDate to);

  /** One keyset page of live entries, newest {@code occurredOn} first, then highest id. */
  @Query(
      """
      SELECT e FROM SymptomEntry e
      WHERE e.userId = :userId
        AND e.deletedAt IS NULL
        AND e.occurredOn >= COALESCE(:from, e.occurredOn)
        AND e.occurredOn <= COALESCE(:to, e.occurredOn)
        AND e.bodyRegion = COALESCE(:bodyRegion, e.bodyRegion)
        AND e.severity >= COALESCE(:minSeverity, e.severity)
        AND (:hasAfter = false
             OR e.occurredOn < :afterDate
             OR (e.occurredOn = :afterDate AND e.id < :afterId))
      ORDER BY e.occurredOn DESC, e.id DESC
      """)
  List<SymptomEntry> findPage(
      @Param("userId") UUID userId,
      @Param("from") LocalDate from,
      @Param("to") LocalDate to,
      @Param("bodyRegion") String bodyRegion,
      @Param("minSeverity") Short minSeverity,
      @Param("hasAfter") boolean hasAfter,
      @Param("afterDate") LocalDate afterDate,
      @Param("afterId") UUID afterId,
      Pageable pageable);
}
