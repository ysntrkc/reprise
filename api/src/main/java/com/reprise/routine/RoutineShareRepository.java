package com.reprise.routine;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RoutineShareRepository extends JpaRepository<RoutineShare, UUID> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM RoutineShare s WHERE s.id = :id")
  Optional<RoutineShare> findByIdForUpdate(@Param("id") UUID id);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM RoutineShare s WHERE s.shareToken = :digest")
  Optional<RoutineShare> findByShareTokenForUpdate(@Param("digest") String digest);

  Optional<RoutineShare> findByShareToken(String digest);

  @Query(
      """
      SELECT COUNT(s) > 0 FROM RoutineShare s
      WHERE s.routineId = :routineId AND s.sharedWithUserId = :recipientId
        AND s.shareToken IS NULL AND s.linkShareId IS NULL
        AND s.status = com.reprise.routine.RoutineShareStatus.PENDING AND s.expiresAt > :now
      """)
  boolean existsPendingEmail(
      @Param("routineId") UUID routineId,
      @Param("recipientId") UUID recipientId,
      @Param("now") Instant now);

  @Query(
      """
      SELECT s FROM RoutineShare s, Routine r
      WHERE r.id = s.routineId AND r.deletedAt IS NULL
        AND s.sharedWithUserId = :userId AND s.shareToken IS NULL AND s.linkShareId IS NULL
        AND s.status = com.reprise.routine.RoutineShareStatus.PENDING AND s.expiresAt > :now
        AND (:hasAfter = false OR s.createdAt < :afterAt
             OR (s.createdAt = :afterAt AND s.id < :afterId))
      ORDER BY s.createdAt DESC, s.id DESC
      """)
  List<RoutineShare> findIncoming(
      @Param("userId") UUID userId,
      @Param("now") Instant now,
      @Param("hasAfter") boolean hasAfter,
      @Param("afterAt") Instant afterAt,
      @Param("afterId") UUID afterId,
      Pageable page);

  @Query(
      """
      SELECT s FROM RoutineShare s
      WHERE s.sharedByUserId = :userId AND s.linkShareId IS NULL
        AND s.routineId = COALESCE(:routineId, s.routineId)
        AND NOT (s.shareToken IS NULL AND s.status = com.reprise.routine.RoutineShareStatus.PENDING)
        AND (:hasAfter = false OR s.createdAt < :afterAt
             OR (s.createdAt = :afterAt AND s.id < :afterId))
      ORDER BY s.createdAt DESC, s.id DESC
      """)
  List<RoutineShare> findOutgoing(
      @Param("userId") UUID userId,
      @Param("routineId") UUID routineId,
      @Param("hasAfter") boolean hasAfter,
      @Param("afterAt") Instant afterAt,
      @Param("afterId") UUID afterId,
      Pageable page);

  @Query(
      """
      SELECT s.linkShareId, COUNT(s) FROM RoutineShare s
      WHERE s.linkShareId IN :linkIds GROUP BY s.linkShareId
      """)
  List<Object[]> countAcceptances(@Param("linkIds") Collection<UUID> linkIds);
}
