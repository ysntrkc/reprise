package com.reprise.exercise;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The two reads {@code ExerciseSyncHandler} needs, and the one restamp the import's confirm ends
 * with, split out of {@code ExerciseRepository} rather than appended to it: that interface is
 * already at Checkstyle's {@code FileLength} ceiling on its own carefully-documented queries, and a
 * second small repository over the same entity is a normal Spring Data shape — each interface gets
 * its own proxy bean.
 *
 * <p><b>Visibility is not a new rule.</b> Both queries below reference {@link
 * ExerciseRepository#VISIBLE_TO_USER} — the same compile-time constant {@code
 * ExerciseRepository.findVisibleIds} builds its own query from — rather than retyping the
 * predicate, so the one JPQL expression has one definition even though it now appears in two
 * interfaces. Deliberately without {@code deletedAt IS NULL}, unlike {@code findVisibleIds}: a
 * tombstone has to reach the client so it can drop its local copy.
 */
interface ExerciseSyncFeedRepository extends Repository<Exercise, UUID> {

  /**
   * One page of the change feed for one user, changed strictly after the cursor position, ordered
   * by the same key the cursor encodes — the exercise analogue of {@code
   * RoutineRepository#findChangedForUser}, whose own javadoc records why the id tie-break is not
   * decoration.
   */
  @Query(
      "SELECT e FROM Exercise e WHERE "
          + ExerciseRepository.VISIBLE_TO_USER
          + " AND (e.updatedAt > :after OR (e.updatedAt = :after AND e.id > :afterId)) "
          + "ORDER BY e.updatedAt ASC, e.id ASC")
  List<Exercise> findChangedForUser(
      @Param("userId") UUID userId,
      @Param("after") Instant after,
      @Param("afterId") UUID afterId,
      Limit limit);

  /** The oldest tombstone still visible to one user — a catalogue one or their own. */
  @Query("SELECT MIN(e.deletedAt) FROM Exercise e WHERE " + ExerciseRepository.VISIBLE_TO_USER)
  Optional<Instant> findOldestTombstone(@Param("userId") UUID userId);

  /**
   * The newest change visible to one user, feeding {@code latestChangeAt}. Behind the same
   * visibility predicate {@link #findChangedForUser} uses, tombstones included: a catalogue row
   * withdrawn since the last pull is still something to fetch.
   */
  @Query("SELECT MAX(e.updatedAt) FROM Exercise e WHERE " + ExerciseRepository.VISIBLE_TO_USER)
  Optional<Instant> findLatestChange(@Param("userId") UUID userId);

  /**
   * Moves {@code updated_at} to {@code at} on the given exercises of {@code userId}, without
   * touching {@code version}. Flushes pending writes first and clears the context after, so no
   * managed copy can later write its old stamp back over this one.
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("UPDATE Exercise e SET e.updatedAt = :at WHERE e.ownerId = :userId AND e.id IN :ids")
  void restamp(
      @Param("userId") UUID userId, @Param("ids") Collection<UUID> ids, @Param("at") Instant at);
}
