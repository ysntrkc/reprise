package com.reprise.session;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Owner lookups for a whole payload at once, one query per level.
 *
 * <p>Each query asks for the ids that exist and are NOT the caller's. It does not filter
 * tombstones: a soft-deleted row still has an owner, and a stranger's deleted session must not come
 * back as an id anybody may write.
 *
 * <p>Its own interface because {@code WorkoutSessionRepository} is at the file-length ceiling that
 * already forced {@code SessionOwnershipGuard}, {@code SessionWritePipeline} and {@code
 * SessionFromRoutineDrafter} out of the service.
 */
interface SessionOwnershipRepository extends Repository<WorkoutSession, UUID> {

  @Query(
      value = "SELECT s.id FROM workout_sessions s WHERE s.id IN :ids AND s.user_id <> :userId",
      nativeQuery = true)
  List<UUID> foreignSessionIds(
      @Param("userId") UUID userId, @Param("ids") Collection<UUID> sessionIds);

  @Query(
      value =
          """
          SELECT se.id FROM session_exercises se
          JOIN workout_sessions s ON s.id = se.session_id
          WHERE se.id IN :ids AND s.user_id <> :userId
          """,
      nativeQuery = true)
  List<UUID> foreignSessionExerciseIds(
      @Param("userId") UUID userId, @Param("ids") Collection<UUID> sessionExerciseIds);

  @Query(
      value =
          """
          SELECT es.id FROM exercise_sets es
          JOIN session_exercises se ON se.id = es.session_exercise_id
          JOIN workout_sessions s ON s.id = se.session_id
          WHERE es.id IN :ids AND s.user_id <> :userId
          """,
      nativeQuery = true)
  List<UUID> foreignSetIds(@Param("userId") UUID userId, @Param("ids") Collection<UUID> setIds);

  @Query(
      value =
          """
          SELECT s.id FROM workout_sessions s
          WHERE s.id IN :ids AND s.user_id = :userId AND s.deleted_at IS NULL
          """,
      nativeQuery = true)
  List<UUID> ownSessionIds(@Param("userId") UUID userId, @Param("ids") Collection<UUID> sessionIds);

  /**
   * Ids that name a row at all -- any owner, tombstoned or not. Asked before an import creates a
   * session with the id its file carries: an id that is already taken, most often by a session of
   * the caller's own that they have since deleted, cannot be inserted again, and one deleted day
   * must not fail the whole restore.
   */
  @Query(value = "SELECT s.id FROM workout_sessions s WHERE s.id IN :ids", nativeQuery = true)
  List<UUID> existingSessionIds(@Param("ids") Collection<UUID> sessionIds);

  /**
   * The caller's own LIVE sessions among {@code ids}, loaded whole -- the rows the import preview
   * judges BR-03 against, in one query rather than one per session.
   */
  List<WorkoutSession> findByIdInAndUserIdAndDeletedAtIsNull(Collection<UUID> ids, UUID userId);
}
