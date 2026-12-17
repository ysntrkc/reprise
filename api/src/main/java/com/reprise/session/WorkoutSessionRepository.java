package com.reprise.session;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.reprise.common.repository.ClientStampedRepository;

/**
 * {@link JpaSpecificationExecutor} carries the history query: {@link SessionSpecifications} builds
 * the filters, composed with {@code Specification.allOf(...)} and ordered by {@code
 * Sort.by(Sort.Order.desc("performedOn"), Sort.Order.desc("id"))} to match {@code
 * idx_sessions_user_performed}.
 */
interface WorkoutSessionRepository
    extends JpaRepository<WorkoutSession, UUID>,
        ClientStampedRepository<WorkoutSession>,
        JpaSpecificationExecutor<WorkoutSession> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      value =
          """
          UPDATE workout_sessions SET place_id = NULL
          WHERE user_id <> :userId AND place_id IN
            (SELECT id FROM places WHERE owner_id = :userId)
          """,
      nativeQuery = true)
  int clearForeignPlaces(@Param("userId") UUID userId);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM workout_sessions WHERE user_id = :userId", nativeQuery = true)
  int purgeForUser(@Param("userId") UUID userId);

  /**
   * The one session a caller may act on: scoped to its owner, tombstones excluded — this is what
   * builds a session's response.
   *
   * <p>The unfiltered counterpart at this level is the inherited {@link JpaRepository#findById},
   * for the same reason {@link SessionExerciseRepository#findBySessionId} and {@link
   * ExerciseSetRepository#findBySessionExerciseIdIn} keep an unfiltered lookup of their own beside
   * a filtered one: reconciling a replacement must be able to see a tombstoned session, because a
   * client re-sending the id of a session it deleted offline has to revive that row rather than
   * insert a second one carrying the same id.
   */
  Optional<WorkoutSession> findByIdAndUserIdAndDeletedAtIsNull(UUID id, UUID userId);

  boolean existsByIdAndUserId(UUID id, UUID userId);

  /**
   * Per exercise id, the caller's most recent completed session containing it.
   *
   * <p>Native because JPQL cannot express {@code DISTINCT ON}, which is what makes this one query
   * rather than one per exercise. {@code CLAUDE.md} forbids raw JDBC in services, not a declared
   * repository query.
   *
   * <p>Three filters carry rulings rather than housekeeping. {@code s.status = 'COMPLETED'}: a
   * draft is a session in progress, and the caller is a client filling one in — were drafts
   * eligible, adding an exercise to today's draft and asking for its last values would return the
   * empty sets just created. The two {@code deleted_at IS NULL} guards: a tombstoned session or
   * entry is invisible everywhere else, and must be here too. {@code ORDER BY} descends by {@code
   * performed_on} then {@code id}, the same total order {@code GET /workout-sessions} pages by —
   * {@code performed_on} is a date, so two sessions in one day is an ordinary week and the id
   * tie-break is what makes the answer one row rather than an arbitrary one.
   *
   * <p>{@code DISTINCT ON} requires its expression to lead the {@code ORDER BY}; that is why {@code
   * se.exercise_id} comes first and is not part of the intended ordering.
   */
  @Query(
      value =
          """
          SELECT DISTINCT ON (se.exercise_id)
                 se.exercise_id AS "exerciseId",
                 s.id           AS "sessionId",
                 s.performed_on AS "performedOn"
          FROM session_exercises se
          JOIN workout_sessions s ON s.id = se.session_id
          WHERE s.user_id = :userId
            AND s.status = 'COMPLETED'
            AND s.deleted_at IS NULL
            AND se.deleted_at IS NULL
            AND se.exercise_id IN (:exerciseIds)
          ORDER BY se.exercise_id, s.performed_on DESC, s.id DESC
          """,
      nativeQuery = true)
  List<LastSessionRow> findLastCompletedPerExercise(
      @Param("userId") UUID userId, @Param("exerciseIds") Collection<UUID> exerciseIds);

  /**
   * Sets {@code updated_at} directly, deliberately outside the entity's normal lifecycle. A JPQL
   * bulk update executes as its own statement and is not subject to optimistic-lock semantics, so
   * unlike a managed-entity mutation it cannot add a second {@code version} increment on top of
   * {@code WorkoutSessionService.replace}'s forced one — the delta {@code SessionReplaceIT} pins
   * (+1 when only the exercise list changed, +2 when a session field changed too) is unaffected by
   * calling this. See {@code replace}'s own javadoc for why the column has to move on every call
   * regardless.
   */
  @Modifying
  @Query(
      """
      UPDATE WorkoutSession s SET s.updatedAt = :updatedAt, s.clientStampVersion = :stampVersion,
          s.clientMutationId = :mutationId WHERE s.id = :id
      """)
  void touchUpdatedAt(
      @Param("id") UUID id,
      @Param("updatedAt") Instant updatedAt,
      @Param("stampVersion") Integer stampVersion,
      @Param("mutationId") UUID mutationId);

  /**
   * Moves {@code updated_at} to {@code at} on the caller's sessions stamped at or after {@code
   * since}, without touching {@code version}. Flushes pending writes first and clears the context
   * after, so no managed copy can later write its old stamp back over this one.
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "UPDATE WorkoutSession s SET s.updatedAt = :at"
          + " WHERE s.userId = :userId AND s.updatedAt >= :since")
  void restampSince(
      @Param("userId") UUID userId, @Param("since") Instant since, @Param("at") Instant at);

  /**
   * One page of the change feed for one user: everything updated strictly after the cursor
   * position, tombstones included, ordered by the same key the cursor encodes.
   *
   * <p>The {@code (updated_at, id)} comparison is written out rather than expressed as a row
   * constructor because JPQL has no tuple comparison. The id tie-break is not decoration: two rows
   * sharing an {@code updated_at} to the microsecond would otherwise straddle a page boundary and
   * one of them would never be delivered.
   */
  @Query(
      """
      SELECT s FROM WorkoutSession s
      WHERE s.userId = :userId
        AND (s.updatedAt > :after OR (s.updatedAt = :after AND s.id > :afterId))
      ORDER BY s.updatedAt ASC, s.id ASC
      """)
  List<WorkoutSession> findChangedForUser(
      @Param("userId") UUID userId,
      @Param("after") Instant after,
      @Param("afterId") UUID afterId,
      Limit limit);

  /**
   * Every set of the caller's that analytics may read, flattened and joined to its session.
   *
   * <p>Native for the {@code CAST(:param AS type) IS NULL} idiom: all three filters are optional
   * and a JPQL {@code :param IS NULL} over an untyped null parameter cannot be planned by Postgres.
   * The casts are what let one query serve both endpoints rather than four near-copies.
   *
   * <p>Five predicates carry rulings rather than housekeeping, and {@code EligibleSetsQueryIT}
   * fails for a different reason if any is removed. {@code s.user_id = :userId} is owner scoping
   * and is in the query rather than applied after loading. {@code s.status = 'COMPLETED'} excludes
   * a session in progress. The three {@code deleted_at IS NULL} guards exclude tombstones at all
   * three levels. {@code es.is_completed} is <b>deliberately stricter than {@code
   * findLastCompletedPerExercise}</b>: "what did I do last time" tolerates an unfinished set in a
   * way "what is my best ever" does not. {@code se.exercise_id IS NOT NULL} excludes a {@code
   * customName}-only entry, which BR-01 permits and which analytics keys on nothing.
   *
   * <p>Warm-ups are <b>not</b> filtered here. That rule is per metric, so that all of it lives in
   * one place rather than half here and half there.
   */
  @Query(
      value =
          """
          SELECT se.exercise_id      AS "exerciseId",
                 s.id                AS "sessionId",
                 s.performed_on      AS "performedOn",
                 es.set_type         AS "setType",
                 es.reps             AS "reps",
                 es.weight_kg        AS "weightKg",
                 es.per_side         AS "perSide",
                 es.duration_seconds AS "durationSeconds",
                 es.distance_km      AS "distanceKm",
                 es.set_index        AS "setIndex"
          FROM exercise_sets es
          JOIN session_exercises se ON se.id = es.session_exercise_id
          JOIN workout_sessions s   ON s.id = se.session_id
          WHERE s.user_id = :userId
            AND s.status = 'COMPLETED'
            AND s.deleted_at IS NULL
            AND se.deleted_at IS NULL
            AND es.deleted_at IS NULL
            AND es.is_completed = true
            AND se.exercise_id IS NOT NULL
            AND (CAST(:exerciseId AS uuid) IS NULL OR se.exercise_id = CAST(:exerciseId AS uuid))
            AND (CAST(:from AS date) IS NULL OR s.performed_on >= CAST(:from AS date))
            AND (CAST(:to AS date) IS NULL OR s.performed_on <= CAST(:to AS date))
          ORDER BY s.performed_on ASC, s.id ASC, se.order_index ASC, es.set_index ASC
          """,
      nativeQuery = true)
  List<SetRow> findEligibleSets(
      @Param("userId") UUID userId,
      @Param("exerciseId") UUID exerciseId,
      @Param("from") LocalDate from,
      @Param("to") LocalDate to);

  /**
   * Every completed live set of the caller's completed live sessions in the range, one row per set,
   * for the training summary. Unlike {@link #findEligibleSets} it keeps free-text entries ({@code
   * exercise_id} NULL, BR-01), whose sets are hard sets with nothing to attribute, and it carries
   * the entry's {@code kind}, which muscle volume needs to leave cardio out.
   */
  @Query(
      value =
          """
          SELECT s.id          AS "sessionId",
                 se.exercise_id AS "exerciseId",
                 se.kind        AS "kind",
                 es.set_type    AS "setType"
          FROM exercise_sets es
          JOIN session_exercises se ON se.id = es.session_exercise_id
          JOIN workout_sessions s   ON s.id = se.session_id
          WHERE s.user_id = :userId
            AND s.status = 'COMPLETED'
            AND s.deleted_at IS NULL
            AND se.deleted_at IS NULL
            AND es.deleted_at IS NULL
            AND es.is_completed = true
            AND s.performed_on BETWEEN :from AND :to
          ORDER BY s.performed_on ASC, s.id ASC, se.order_index ASC, es.set_index ASC
          """,
      nativeQuery = true)
  List<SummarySetRow> findSummarySets(
      @Param("userId") UUID userId, @Param("from") LocalDate from, @Param("to") LocalDate to);

  /** One date per completed live session in the range, set or no sets, for the summary. */
  @Query(
      """
      SELECT s.performedOn FROM WorkoutSession s
      WHERE s.userId = :userId AND s.status = com.reprise.session.SessionStatus.COMPLETED
        AND s.deletedAt IS NULL AND s.performedOn BETWEEN :from AND :to
      ORDER BY s.performedOn ASC
      """)
  List<LocalDate> findCompletedSessionDates(
      @Param("userId") UUID userId, @Param("from") LocalDate from, @Param("to") LocalDate to);

  /** The oldest tombstone still present for one user, feeding the sync status horizon. */
  @Query("SELECT MIN(s.deletedAt) FROM WorkoutSession s WHERE s.userId = :userId")
  Optional<Instant> findOldestTombstone(@Param("userId") UUID userId);

  /**
   * The newest change for one user, feeding {@code latestChangeAt}. Over the same rows {@link
   * #findChangedForUser} walks, tombstones included: a deletion is still something to pull.
   */
  @Query("SELECT MAX(s.updatedAt) FROM WorkoutSession s WHERE s.userId = :userId")
  Optional<Instant> findLatestChange(@Param("userId") UUID userId);

  /**
   * Dates for the given sessions of the caller's, including tombstoned sessions.
   *
   * <p>Deliberately does not filter {@code deletedAt}: historical exports and symptom links must
   * resolve dates for deleted sessions.
   */
  @Query(
      """
      SELECT s.id, s.performedOn FROM WorkoutSession s
      WHERE s.userId = :userId AND s.id IN :ids
      """)
  List<Object[]> findHistoricalDates(@Param("userId") UUID userId, @Param("ids") Set<UUID> ids);

  /** Soft-deleted session ids among the given ids for this caller. */
  @Query(
      """
      SELECT s.id FROM WorkoutSession s
      WHERE s.userId = :userId
        AND s.id IN :ids
        AND s.deletedAt IS NOT NULL
      """)
  Set<UUID> findDeletedSessionIds(@Param("userId") UUID userId, @Param("ids") Set<UUID> ids);
}
