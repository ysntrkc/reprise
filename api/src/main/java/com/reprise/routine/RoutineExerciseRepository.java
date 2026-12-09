package com.reprise.routine;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RoutineExerciseRepository extends JpaRepository<RoutineExercise, UUID> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      value =
          """
          DELETE FROM routine_exercises re USING routines r
          WHERE re.routine_id = r.id AND r.owner_id = :userId
          """,
      nativeQuery = true)
  int purgeForOwner(@Param("userId") UUID userId);

  List<RoutineExercise> findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(UUID routineId);

  /**
   * Every child of one routine, <b>tombstoned rows included</b> — which is the whole reason it
   * exists beside the filtered lookup above. Reconciling a replacement has to see the tombstones: a
   * client re-sending the id of an entry it deleted earlier must revive that row, and a lookup that
   * hid it would insert a second row carrying the same client id instead. The sync feed could then
   * not tell which of the two the client means.
   *
   * <p>Unordered, deliberately. The caller indexes the result by id and reads its order from the
   * payload, so a sort here would be work no reader of it needs.
   */
  List<RoutineExercise> findByRoutineId(UUID routineId);

  /** For a page of routines at once — a per-routine call would be an N+1 over the page. */
  List<RoutineExercise> findByRoutineIdInAndDeletedAtIsNull(Collection<UUID> routineIds);
}
