package com.reprise.session;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * A session's detail response, assembled from an already-loaded row: its live exercises, and each
 * of their live sets — the same two-query shape {@link SessionSetLoader}'s own javadoc describes,
 * shared by every route that answers with a session's own detail ({@link
 * WorkoutSessionService#get}, {@code patch}, {@code complete} and {@code reopen} all call it).
 *
 * <p>Separate from {@link WorkoutSessionService} for the reason {@link SessionFieldWriter} and
 * {@link SessionPageReader} are: the service class sits under Checkstyle's {@code FileLength
 * max=300} with more tasks still to extend it, so this assembly step belongs to its own
 * collaborator rather than staying a private method on the class that is closest to the limit.
 *
 * <p><b>The method is {@code static}, and the repositories and mapper arrive as parameters</b>, for
 * the identical reason {@link SessionPageReader#list} and {@link SessionSetLoader#liveByExercise}
 * do: it keeps {@code WorkoutSessionService}'s own constructor unchanged, so adding this
 * collaborator touches no test file that builds a {@code WorkoutSessionService} by hand.
 */
final class SessionDetailAssembler {

  private SessionDetailAssembler() {}

  /**
   * {@code session}'s own fields, paired with its live exercises and their live sets — two queries
   * for the children, not N+1: {@code sessionExerciseRepository}'s own finder for the exercise
   * list, then {@link SessionSetLoader#liveByExercise} for every one of their sets in one call.
   */
  static WorkoutSessionResponse assemble(
      SessionExerciseRepository sessionExerciseRepository,
      ExerciseSetRepository exerciseSetRepository,
      SessionMapper sessionMapper,
      WorkoutSession session,
      UUID sessionId) {
    List<SessionExercise> exercises =
        sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(sessionId);
    return sessionMapper.toDetail(
        session, exercises, SessionSetLoader.liveByExercise(exerciseSetRepository, exercises));
  }

  /**
   * {@link #assemble}'s tombstoned-copy counterpart — every exercise and set tombstoned <b>with</b>
   * the session's own delete, not the live-only lists {@link #assemble} reads. Reads the unfiltered
   * {@link SessionExerciseRepository#findBySessionId} rather than the live-only lookup, and keeps
   * only the children whose {@code deletedAt} equals the session's own.
   *
   * <p>{@code WorkoutSessionService.delete}'s {@code deletedAt} is read once and handed to both the
   * root and {@link SessionExerciseReconciler#tombstoneAll} for every exercise and set it touches,
   * so equality is exactly "was live and was removed by this delete" — an exercise (or a set) an
   * earlier replacement had already dropped carries an earlier instant and is correctly excluded,
   * because it was not part of the session at the moment this delete happened. The live-only lookup
   * {@link #assemble} uses would answer every deleted session with an empty exercise list
   * regardless of what it held, indistinguishable from a session that never logged anything — spec
   * §3.4 exists precisely so the user can choose restore-or-discard by seeing what was actually
   * there.
   */
  static WorkoutSessionResponse assembleIncludingTombstoned(
      SessionExerciseRepository sessionExerciseRepository,
      ExerciseSetRepository exerciseSetRepository,
      SessionMapper sessionMapper,
      WorkoutSession session) {
    List<SessionExercise> exercises =
        sessionExerciseRepository.findBySessionId(session.getId()).stream()
            .filter(exercise -> session.getDeletedAt().equals(exercise.getDeletedAt()))
            .sorted(Comparator.comparing(SessionExercise::getOrderIndex))
            .toList();
    Map<UUID, List<ExerciseSet>> setsByExercise =
        SessionSetLoader.tombstonedWith(exerciseSetRepository, exercises, session.getDeletedAt());
    return sessionMapper.toDetail(session, exercises, setsByExercise);
  }
}
