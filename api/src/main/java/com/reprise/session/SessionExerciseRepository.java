package com.reprise.session;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SessionExerciseRepository extends JpaRepository<SessionExercise, UUID> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      value =
          """
          DELETE FROM session_exercises se USING workout_sessions s
          WHERE se.session_id = s.id AND s.user_id = :userId
          """,
      nativeQuery = true)
  int purgeForUser(@Param("userId") UUID userId);

  /** Live exercises of one session, in display order — this is what builds a session's response. */
  List<SessionExercise> findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(UUID sessionId);

  /**
   * Every child of one session, <b>tombstoned rows included</b> — which is the whole reason it
   * exists beside the filtered lookup above. Reconciling a replacement has to see the tombstones: a
   * client re-sending the id of an entry it deleted offline must revive that row, and a lookup that
   * hid it would insert a second row carrying the same client id instead. The sync feed could then
   * not tell which of the two the client means.
   *
   * <p>Unordered, deliberately, as {@code RoutineExerciseRepository.findByRoutineId} is: a
   * reconciler indexes the result by id and reads order from the payload it was sent, not from this
   * query.
   */
  List<SessionExercise> findBySessionId(UUID sessionId);

  /**
   * Live exercises of several sessions at once, tombstones excluded — a per-session call would be
   * an N+1 over a page of sessions.
   *
   * <p>An empty {@code sessionIds} is not special-cased here. Spring Data's derived {@code …In(…)}
   * converts an empty collection to a bound {@code NULL} — {@code
   * ParameterMetadataProvider$ParameterMetadata.toCollection} — rather than rewriting the clause
   * the way Hibernate does for a hand-written query, so it becomes {@code session_id IN (NULL)} and
   * matches zero rows. That happens to be the right answer here, but a caller must not lean on the
   * same reasoning for a derived {@code NotIn} query, where "not in the empty set" should match
   * everything and {@code NOT IN (NULL)} would not.
   */
  List<SessionExercise> findBySessionIdInAndDeletedAtIsNull(Collection<UUID> sessionIds);

  /**
   * The live entries of the given sessions naming one of the given exercises — the second of the
   * three queries behind last-values.
   *
   * <p><b>The caller must filter the result to its own {@code (sessionId, exerciseId)} pairs.</b>
   * This is a cross product of two lists: asked for sessions {A, B} and exercises {X, Y}, it will
   * return X in B even when X's winning session was A. {@link LastValuesReader} narrows it; the
   * alternative is a query with a composite {@code IN}, which Spring Data cannot derive and which
   * would buy nothing at these sizes.
   */
  List<SessionExercise> findBySessionIdInAndExerciseIdInAndDeletedAtIsNullOrderByOrderIndexAsc(
      Collection<UUID> sessionIds, Collection<UUID> exerciseIds);
}
