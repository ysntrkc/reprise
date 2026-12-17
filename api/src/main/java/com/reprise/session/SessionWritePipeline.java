package com.reprise.session;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.exercise.Exercise;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.WorkoutSessionResponse;

import lombok.RequiredArgsConstructor;

/**
 * The insert sequence a new session runs, whether it starts empty from {@link
 * WorkoutSessionService#create} or pre-populated from a routine the caller owns, through {@code
 * draftFromRoutine}. Extracted from {@code create} for the same reason {@link
 * SessionDetailAssembler}, {@link SessionPageReader} and {@link SessionFieldWriter} were: the
 * service class sits under Checkstyle's {@code FileLength max=300} with more tasks still to extend
 * it.
 *
 * <p><b>Unlike those three, this collaborator is {@code @Component}-injected rather than a static,
 * parameter-fed class.</b> {@link #insert} is called from a second caller today, {@link
 * SessionFromRoutineDrafter}, and threading six collaborators as parameters at two call sites would
 * be worse than the one constructor argument {@link WorkoutSessionService} gains instead — the
 * shape {@link SessionExerciseReconciler} and {@link SessionExerciseResolver} already use for the
 * identical reason.
 */
@Component
@RequiredArgsConstructor
class SessionWritePipeline {

  private final WorkoutSessionRepository workoutSessionRepository;
  private final SessionExerciseResolver sessionExerciseResolver;
  private final SessionExerciseReconciler sessionExerciseReconciler;
  private final ExerciseSetRepository exerciseSetRepository;
  private final SessionMapper sessionMapper;
  private final Clock clock;
  private final PlaceLinkResolver placeLinkResolver;

  /**
   * The seven steps every session insert runs, in this fixed order: BR-01 first, because refusing a
   * malformed entry costs nothing and resolving ids for a payload already known to be bad costs a
   * round trip; distinct ids second, before anything is built; visibility third; the catalogue's
   * {@code bodyweight} and kind seeds next, on ids the step before confirmed the caller may use;
   * dense ordering after that, on the entries that survived; the write last, parent before children
   * so the foreign key is satisfiable.
   *
   * <p><b>The bodyweight seed runs even for {@code draftFromRoutine}, which skips the visibility
   * check.</b> It costs that caller nothing: every entry a routine composes already states its flag
   * — {@code RoutineExerciseResponse.bodyweight} is a primitive — so {@link
   * SessionExerciseResolver#withSeededBodyweight} finds nothing unseeded and asks the catalogue no
   * question at all. Making it conditional would buy no query and would leave the seed's one call
   * site looking like the visibility check's exception rather than the rule.
   *
   * <p><b>{@code checkVisibility} is false for exactly one caller:</b> {@code draftFromRoutine},
   * whose entries come from a routine the caller owns and which therefore passed {@link
   * com.reprise.exercise.ExerciseVisibility} when that routine was written. This is {@code
   * duplicate}'s argument, and it rests on one condition — that a copy's children are always the
   * caller's own prior write (API Endpoints, {@code POST /routines/{id}/duplicate}) — now carrying
   * two routes rather than one.
   *
   * <p>{@code routineId} is written in the same {@link SessionFieldWriter#insert} that creates the
   * row, not in a second write afterward: {@code create} — the only other caller — passes {@code
   * null}, and {@code draftFromRoutine} passes the routine it drafted from. A second {@code UPDATE}
   * after this one would bump the row's {@code version} off 0 and move its {@code updatedAt} past
   * its {@code created_at}, for a row nobody has edited yet.
   */
  WorkoutSessionResponse insert(
      UUID userId,
      CreateSessionRequest request,
      boolean checkVisibility,
      UUID routineId,
      UUID mutationId) {
    List<SessionExerciseFields> entries = request.exercises();
    SessionPayloadRules.requireIdentified(entries);
    SessionPayloadRules.requireDistinctIds(entries);
    Map<UUID, Exercise> exercises =
        sessionExerciseResolver.resolveVisible(userId, entries, checkVisibility);
    List<SessionExerciseFields> seeded =
        sessionExerciseResolver.withSeededBodyweight(userId, entries);
    seeded = sessionExerciseResolver.withSeededKind(userId, seeded);
    SessionPayloadRules.requireTargetSetRepsOnStrength(seeded);
    List<SessionExerciseFields> denseWithSets =
        sessionExerciseResolver.inDenseOrderWithSets(seeded);
    WorkoutSession session =
        SessionFieldWriter.insert(
            workoutSessionRepository, userId, request, routineId, placeLinkResolver, mutationId);
    List<SessionExercise> children =
        sessionExerciseReconciler.reconcile(
            session.getId(), denseWithSets, clock.instant(), exercises);
    Map<UUID, List<ExerciseSet>> setsByExercise =
        SessionSetLoader.liveByExercise(exerciseSetRepository, children);
    return sessionMapper.toDetail(session, children, setsByExercise);
  }
}
