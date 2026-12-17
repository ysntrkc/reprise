package com.reprise.routine;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.reprise.common.repository.ClientStampedRepository;

interface RoutineRepository extends JpaRepository<Routine, UUID>, ClientStampedRepository<Routine> {

  /** Holds the row until commit, so a concurrent delete or replace cannot interleave a copy. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT r FROM Routine r WHERE r.id = :id")
  Optional<Routine> findByIdForUpdate(@Param("id") UUID id);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      value =
          """
          UPDATE routines SET origin_routine_id = NULL
          WHERE owner_id <> :userId AND origin_routine_id IN
            (SELECT id FROM routines WHERE owner_id = :userId)
          """,
      nativeQuery = true)
  int clearForeignOrigins(@Param("userId") UUID userId);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      value =
          """
          UPDATE routines SET place_id = NULL
          WHERE owner_id <> :userId AND place_id IN
            (SELECT id FROM places WHERE owner_id = :userId)
          """,
      nativeQuery = true)
  int clearForeignPlaces(@Param("userId") UUID userId);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM routines WHERE owner_id = :userId", nativeQuery = true)
  int purgeForOwner(@Param("userId") UUID userId);

  /**
   * One page of the owner's routines, ordered by name then id so the order is total and the cursor
   * is stable. Both cursor parameters are null on the first page; the {@code :afterName is null}
   * guard is what makes one query serve both cases.
   */
  @Query(
      """
      SELECT r FROM Routine r
      WHERE r.ownerId = :ownerId
        AND r.deletedAt IS NULL
        AND (:includeArchived = true OR r.archived = false)
        AND (:afterName IS NULL
             OR r.name > :afterName
             OR (r.name = :afterName AND r.id > :afterId))
      ORDER BY r.name ASC, r.id ASC
      """)
  List<Routine> findPage(
      @Param("ownerId") UUID ownerId,
      @Param("includeArchived") boolean includeArchived,
      @Param("afterName") String afterName,
      @Param("afterId") UUID afterId,
      Pageable pageable);

  /**
   * Every live routine owned by the caller, archived routines included, ordered by name then id.
   */
  @Query(
      """
      SELECT r FROM Routine r
      WHERE r.ownerId = :ownerId
        AND r.deletedAt IS NULL
      ORDER BY r.name ASC, r.id ASC
      """)
  List<Routine> findArchiveRoots(@Param("ownerId") UUID ownerId);

  /**
   * Sets {@code updated_at} directly, deliberately outside the entity's normal lifecycle. A JPQL
   * bulk update executes as its own statement and is not subject to optimistic-lock semantics, so
   * unlike a managed-entity mutation it cannot add a second {@code version} increment on top of
   * {@code RoutineService.replace}'s forced one — the delta {@code RoutineReplaceIT} pins (+1 when
   * no routine field changed, +2 when one did) is unaffected by calling this. See {@code replace}'s
   * own javadoc for why the column has to move on every call regardless.
   */
  @Modifying
  @Query(
      """
      UPDATE Routine r SET r.updatedAt = :updatedAt, r.clientStampVersion = :stampVersion,
          r.clientMutationId = :mutationId WHERE r.id = :id
      """)
  void touchUpdatedAt(
      @Param("id") UUID id,
      @Param("updatedAt") Instant updatedAt,
      @Param("stampVersion") Integer stampVersion,
      @Param("mutationId") UUID mutationId);

  /**
   * One page of the change feed for one user: everything updated strictly after the cursor
   * position, tombstones included, ordered by the same key the cursor encodes. The routine analogue
   * of {@code WorkoutSessionRepository#findChangedForUser} — see that method's own javadoc for why
   * the id tie-break is not decoration.
   */
  @Query(
      """
      SELECT r FROM Routine r
      WHERE r.ownerId = :ownerId
        AND (r.updatedAt > :after OR (r.updatedAt = :after AND r.id > :afterId))
      ORDER BY r.updatedAt ASC, r.id ASC
      """)
  List<Routine> findChangedForUser(
      @Param("ownerId") UUID ownerId,
      @Param("after") Instant after,
      @Param("afterId") UUID afterId,
      Limit limit);

  /** The oldest tombstone still present for one user, feeding the sync status horizon. */
  @Query("SELECT MIN(r.deletedAt) FROM Routine r WHERE r.ownerId = :ownerId")
  Optional<Instant> findOldestTombstone(@Param("ownerId") UUID ownerId);

  /**
   * The newest change for one user, feeding {@code latestChangeAt}. Over the same rows {@link
   * #findChangedForUser} walks, tombstones included: a deletion is still something to pull.
   */
  @Query("SELECT MAX(r.updatedAt) FROM Routine r WHERE r.ownerId = :ownerId")
  Optional<Instant> findLatestChange(@Param("ownerId") UUID ownerId);
}
