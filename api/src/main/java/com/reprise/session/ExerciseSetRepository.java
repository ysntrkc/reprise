package com.reprise.session;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ExerciseSetRepository extends JpaRepository<ExerciseSet, UUID> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      value =
          """
          DELETE FROM exercise_sets es USING session_exercises se, workout_sessions s
          WHERE es.session_exercise_id = se.id AND se.session_id = s.id AND s.user_id = :userId
          """,
      nativeQuery = true)
  int purgeForUser(@Param("userId") UUID userId);

  /**
   * Live sets of one or several session exercises, in display order — this is what builds a
   * session's response. Takes a collection so a whole session's sets come back in one call rather
   * than one query per exercise.
   */
  List<ExerciseSet> findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
      Collection<UUID> sessionExerciseIds);

  /**
   * Every set of one or several session exercises, <b>tombstoned rows included</b> — which is the
   * whole reason it exists beside the filtered lookup above. Reconciling a replacement has to see
   * the tombstones: a client re-sending the id of a set it deleted offline must revive that row,
   * and a lookup that hid it would insert a second row carrying the same client id instead.
   *
   * <p>Unordered, for the same reason {@link SessionExerciseRepository#findBySessionId} is: a
   * reconciler indexes the result by id and reads order from the payload it was sent.
   *
   * <p>An empty {@code sessionExerciseIds} binds to a single {@code NULL} rather than an empty list
   * — see {@link SessionExerciseRepository#findBySessionIdInAndDeletedAtIsNull} — so this matches
   * zero rows rather than throwing, and a caller must guard the empty case itself rather than lean
   * on that for anything but {@code In}.
   */
  List<ExerciseSet> findBySessionExerciseIdIn(Collection<UUID> sessionExerciseIds);
}
