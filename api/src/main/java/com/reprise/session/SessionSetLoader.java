package com.reprise.session;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Every live set of a session's exercises, grouped by the exercise that owns it — one query for the
 * whole list rather than one per exercise.
 *
 * <p>Separate from {@link WorkoutSessionService} for the reason {@link SessionPageReader} and
 * {@link SessionFieldWriter} are: the service class sits under Checkstyle's {@code FileLength
 * max=300} with more tasks still to extend it, so this read — shared by every route that answers
 * with a session's own detail — belongs to its own collaborator. {@code create} and {@code replace}
 * call it directly; {@code get}, {@code patch}, {@code complete} and {@code reopen} reach it
 * through {@link SessionDetailAssembler}, which carries the correct list in full.
 *
 * <p><b>The method is {@code static}, and the repository arrives as a parameter</b>, for the
 * identical reason {@link SessionPageReader#list} does: it keeps {@code WorkoutSessionService}'s
 * own constructor unchanged, so adding this collaborator touches no test file that builds a {@code
 * WorkoutSessionService} by hand.
 */
final class SessionSetLoader {

  private SessionSetLoader() {}

  /**
   * Every live set of the given exercises, grouped by the exercise that owns it — one query for the
   * whole list, guarding the empty case itself rather than spending a round trip on a session with
   * no exercises at all to prove it finds nothing, the same guard {@link
   * SessionExerciseReconciler#loadStoredSets} keeps for the identical reason.
   */
  static Map<UUID, List<ExerciseSet>> liveByExercise(
      ExerciseSetRepository repository, List<SessionExercise> exercises) {
    if (exercises.isEmpty()) {
      return Map.of();
    }
    List<UUID> ids = exercises.stream().map(SessionExercise::getId).toList();
    Map<UUID, List<ExerciseSet>> bySessionExercise = new HashMap<>();
    for (ExerciseSet set :
        repository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(ids)) {
      bySessionExercise
          .computeIfAbsent(set.getSessionExerciseId(), key -> new ArrayList<>())
          .add(set);
    }
    return bySessionExercise;
  }

  /**
   * Every set tombstoned at exactly {@code deletedAt}, grouped by the exercise that owns it — the
   * counterpart to {@link #liveByExercise} for {@link
   * SessionDetailAssembler#assembleIncludingTombstoned}. A set an earlier edit already dropped
   * carries an earlier instant and is excluded here, so only the sets tombstoned by the same delete
   * that tombstoned {@code exercises} itself appear — see that method's own javadoc for why
   * equality, not "any tombstone", is the right filter.
   */
  static Map<UUID, List<ExerciseSet>> tombstonedWith(
      ExerciseSetRepository repository, List<SessionExercise> exercises, Instant deletedAt) {
    if (exercises.isEmpty()) {
      return Map.of();
    }
    List<UUID> ids = exercises.stream().map(SessionExercise::getId).toList();
    Map<UUID, List<ExerciseSet>> bySessionExercise = new HashMap<>();
    for (ExerciseSet set : repository.findBySessionExerciseIdIn(ids)) {
      if (deletedAt.equals(set.getDeletedAt())) {
        bySessionExercise
            .computeIfAbsent(set.getSessionExerciseId(), key -> new ArrayList<>())
            .add(set);
      }
    }
    for (List<ExerciseSet> sets : bySessionExercise.values()) {
      sets.sort(Comparator.comparing(ExerciseSet::getSetIndex));
    }
    return bySessionExercise;
  }
}
