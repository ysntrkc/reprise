package com.reprise.place;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.reprise.common.repository.ClientStampedRepository;

interface PlaceRepository extends JpaRepository<Place, UUID>, ClientStampedRepository<Place> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM places WHERE owner_id = :userId", nativeQuery = true)
  int purgeForOwner(@Param("userId") UUID userId);

  boolean existsByIdAndOwnerId(UUID id, UUID ownerId);

  List<Place> findByOwnerIdAndArchivedFalseAndDeletedAtIsNullOrderByNameAsc(UUID ownerId);

  /** Every live place owned by the caller, archived places included, ordered by name then id. */
  @Query(
      """
      SELECT p FROM Place p
      WHERE p.ownerId = :ownerId
        AND p.deletedAt IS NULL
      ORDER BY p.name ASC, p.id ASC
      """)
  List<Place> findArchiveRoots(@Param("ownerId") UUID ownerId);

  /**
   * One page of the change feed for one user, changed strictly after the cursor position, ordered
   * by the same key the cursor encodes — the place analogue of {@code
   * ExerciseSyncFeedRepository#findChangedForUser}, whose own javadoc records why the id tie-break
   * is not decoration.
   */
  @Query(
      """
      SELECT p FROM Place p
      WHERE p.ownerId = :ownerId
        AND (p.updatedAt > :after OR (p.updatedAt = :after AND p.id > :afterId))
      ORDER BY p.updatedAt ASC, p.id ASC
      """)
  List<Place> findChangedForOwner(
      @Param("ownerId") UUID ownerId,
      @Param("after") Instant after,
      @Param("afterId") UUID afterId,
      Limit limit);

  /** The oldest tombstone still present for one owner — see {@link Place}: unreachable today. */
  @Query(
      "SELECT min(p.deletedAt) FROM Place p WHERE p.ownerId = :ownerId AND p.deletedAt IS NOT NULL")
  Optional<Instant> findOldestTombstone(@Param("ownerId") UUID ownerId);

  /** The newest change for one owner, feeding {@code latestChangeAt}. */
  @Query("SELECT max(p.updatedAt) FROM Place p WHERE p.ownerId = :ownerId")
  Optional<Instant> findLatestChange(@Param("ownerId") UUID ownerId);
}
