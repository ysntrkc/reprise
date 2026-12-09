package com.reprise.routine;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.reprise.exception.ResourceNotFoundException;
import com.reprise.routine.dto.response.RoutineDetailResponse;

/**
 * One routine of the caller's own, with the exercises it still has — the ownership resolve, the
 * live-entry load and the mapping that {@link RoutineService#get} performed inline until
 * sub-project 2c gave it a second caller.
 *
 * <p>Separate from {@link RoutineService} because {@link RoutineTemplateAdapter} needs this exact
 * combination too, and cannot reach it through {@code RoutineService} without depending on it — see
 * that class's own javadoc for why that dependency is refused. A static, parameter-fed reader is
 * what lets both callers reach the identical logic without either one depending on the other.
 *
 * <p><b>The methods are {@code static}, and the repositories and mapper arrive as parameters</b>,
 * for the same reason {@link RoutinePageReader#list} and {@code SessionDetailAssembler.assemble}
 * do: it keeps {@code RoutineService}'s own constructor unchanged, so extracting this collaborator
 * touches no test file that builds a {@code RoutineService} by hand.
 */
final class RoutineDetailReader {

  private RoutineDetailReader() {}

  /** One routine of the caller's own, with the exercises it still has. */
  static RoutineDetailResponse read(
      RoutineRepository routineRepository,
      RoutineExerciseRepository routineExerciseRepository,
      RoutineMapper routineMapper,
      UUID userId,
      UUID routineId) {
    return readLive(
        routineExerciseRepository, routineMapper, require(routineRepository, userId, routineId));
  }

  static RoutineDetailResponse readLive(
      RoutineExerciseRepository exercises, RoutineMapper mapper, Routine routine) {
    return mapper.toDetail(
        routine, exercises.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routine.getId()));
  }

  /**
   * A routine the caller may see: theirs, and not tombstoned. Anything else is 404 — a routine that
   * does not exist, one that was deleted and one belonging to someone else are one answer, because
   * a distinguishable refusal tells the caller that a stranger's routine exists.
   */
  static Routine require(RoutineRepository routineRepository, UUID userId, UUID routineId) {
    return routineRepository
        .findById(routineId)
        .filter(routine -> !routine.isDeleted())
        .filter(routine -> routine.getOwnerId().equals(userId))
        .orElseThrow(() -> new ResourceNotFoundException("Routine not found"));
  }

  /**
   * {@link #read}'s own assembly, without its "not tombstoned" filter — for {@code
   * RoutineSyncHandler} to build the server's copy of a row it has already resolved as the caller's
   * own and tombstoned. Spec §3.4: an edit against a deleted row is a conflict the user resolves by
   * seeing what was there, not a silent 404.
   *
   * <p><b>Reads the unfiltered {@code findByRoutineId}, not the live-only lookup {@link #read}
   * uses, and keeps only the children whose {@code deletedAt} equals the routine's own.</b> {@code
   * RoutineService.delete}'s {@code deletedAt} is read once and handed to both the root and {@link
   * RoutineExerciseReconciler#tombstoneAll} for every child it touches, so equality is exactly "was
   * live and was removed by this delete" — a child a replacement had already dropped earlier
   * carries an earlier instant and is correctly excluded, because it was not part of the routine at
   * the moment this delete happened. The live-only lookup would answer every deleted routine with
   * an empty list regardless of what it held, indistinguishable from a routine that never had any
   * exercises — spec §3.4 exists precisely so the user can choose restore-or-discard by seeing what
   * was actually there.
   */
  static RoutineDetailResponse readIncludingTombstoned(
      RoutineExerciseRepository routineExerciseRepository,
      RoutineMapper routineMapper,
      Routine routine) {
    List<RoutineExercise> children =
        routineExerciseRepository.findByRoutineId(routine.getId()).stream()
            .filter(child -> routine.getDeletedAt().equals(child.getDeletedAt()))
            .sorted(Comparator.comparing(RoutineExercise::getOrderIndex))
            .toList();
    return routineMapper.toDetail(routine, children);
  }
}
