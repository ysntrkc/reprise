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

interface SymptomIssueRepository extends ClientStampedRepository<SymptomIssue> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM symptom_issues WHERE user_id = :userId", nativeQuery = true)
  int purgeForUser(@Param("userId") UUID userId);

  SymptomIssue saveAndFlush(SymptomIssue issue);

  Optional<SymptomIssue> findByIdAndUserId(UUID id, UUID userId);

  boolean existsByIdAndUserId(UUID id, UUID userId);

  @Query("SELECT (i.userId = :userId) FROM SymptomIssue i WHERE i.id = :id")
  Optional<Boolean> ownerMatches(@Param("userId") UUID userId, @Param("id") UUID id);

  List<SymptomIssue> findAllByUserIdAndIdIn(UUID userId, Collection<UUID> ids);

  @Query(
      "SELECT min(i.deletedAt) FROM SymptomIssue i"
          + " WHERE i.userId = :userId AND i.deletedAt IS NOT NULL")
  Optional<Instant> findOldestTombstone(@Param("userId") UUID userId);

  @Query("SELECT max(i.updatedAt) FROM SymptomIssue i WHERE i.userId = :userId")
  Optional<Instant> findLatestChange(@Param("userId") UUID userId);

  @Query(
      """
      SELECT i.id FROM SymptomIssue i
      WHERE i.userId = :userId
        AND (i.updatedAt > :after OR (i.updatedAt = :after AND i.id > :afterId))
      ORDER BY i.updatedAt ASC, i.id ASC
      """)
  List<UUID> findChangedIdsForUser(
      @Param("userId") UUID userId,
      @Param("after") Instant after,
      @Param("afterId") UUID afterId,
      Limit limit);

  @Query(
      """
      SELECT i FROM SymptomIssue i
      WHERE i.userId = :userId
        AND i.deletedAt IS NULL
      ORDER BY i.openedOn, i.id
      """)
  List<SymptomIssue> findExportIssues(@Param("userId") UUID userId);

  /** One keyset page of live issues, newest {@code openedOn} first, then highest id. */
  @Query(
      """
      SELECT i FROM SymptomIssue i
      WHERE i.userId = :userId
        AND i.deletedAt IS NULL
        AND (:hasAfter = false
             OR i.openedOn < :afterDate
             OR (i.openedOn = :afterDate AND i.id < :afterId))
      ORDER BY i.openedOn DESC, i.id DESC
      """)
  List<SymptomIssue> findPage(
      @Param("userId") UUID userId,
      @Param("hasAfter") boolean hasAfter,
      @Param("afterDate") LocalDate afterDate,
      @Param("afterId") UUID afterId,
      Pageable pageable);
}
