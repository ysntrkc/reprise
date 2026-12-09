package com.reprise.session;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.reprise.exercise.Exercise;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.session.dto.response.WorkoutSessionSummary;

/**
 * Session entities to their responses, three levels deep, and the request field DTOs to the same
 * responses for dry-run previews.
 *
 * <p>Neither {@link WorkoutSession} nor {@link SessionExercise} carries a JPA association to its
 * children — both are plain {@code UUID} foreign keys, for the reason given on each entity — so, as
 * in {@link com.reprise.routine.RoutineMapper}, the caller is the only layer that knows which
 * children belong to which parent and in what order. The default method below is where a session's
 * two levels of children are paired up: MapStruct maps a single element and a same-sized list
 * automatically, but it has no way to look a {@code List<ExerciseSet>} up in a {@code Map} keyed by
 * the exercise that owns it, so that pairing is written out here rather than left to inference.
 */
@Mapper(componentModel = "spring")
interface SessionMapper {

  ExerciseSetResponse toResponse(ExerciseSet set);

  @Mapping(target = "sets", source = "sets")
  SessionExerciseResponse toResponse(SessionExercise exercise, List<ExerciseSetResponse> sets);

  @Mapping(target = "exercises", source = "exercises")
  WorkoutSessionResponse toDetail(WorkoutSession session, List<SessionExerciseResponse> exercises);

  /** A preview uses the same equipment default for sidedness as a persisted set. */
  @Mapping(target = "perSide", expression = "java(ExerciseSetReconciler.perSide(set, exercise))")
  ExerciseSetResponse toPreview(ExerciseSetFields set, @Context Exercise exercise);

  /**
   * A dry-run preview's exercise. {@code supersetGroup} is the key the write path would keep after
   * its adjacency pass, not necessarily the entry's own; an absent {@code bodyweight} previews as
   * {@code false}.
   */
  @Mapping(target = "supersetGroup", source = "supersetGroup")
  @Mapping(target = "sets", source = "entry.sets")
  SessionExerciseResponse toPreview(
      SessionExerciseFields entry, UUID supersetGroup, @Context Exercise exercise);

  /**
   * One row of the history page. {@code exerciseCount} arrives as a second parameter for the same
   * reason {@link com.reprise.routine.RoutineMapper#toSummary} takes one: it is counted over the
   * whole page in one query by {@link SessionPageReader}, so the session alone cannot answer it.
   */
  @Mapping(target = "exerciseCount", source = "exerciseCount")
  WorkoutSessionSummary toSummary(WorkoutSession session, int exerciseCount);

  /**
   * The entry point every write path calls: a session, its exercises, and the sets each of those
   * exercises owns, still grouped by the exercise's own id — the shape {@link
   * SessionExerciseReconciler#reconcile} and a follow-up set query naturally produce. An exercise
   * with no entry in {@code setsByExercise} maps to an empty list rather than a lookup failure — a
   * freshly written exercise with no sets yet is legal, and every set query in this package already
   * omits an exercise it found nothing for rather than mapping it to an empty list explicitly.
   */
  default WorkoutSessionResponse toDetail(
      WorkoutSession session,
      List<SessionExercise> exercises,
      Map<UUID, List<ExerciseSet>> setsByExercise) {
    List<SessionExerciseResponse> exerciseResponses =
        exercises.stream()
            .map(
                exercise ->
                    toResponse(
                        exercise,
                        toSetResponses(setsByExercise.getOrDefault(exercise.getId(), List.of()))))
            .toList();
    return toDetail(session, exerciseResponses);
  }

  private List<ExerciseSetResponse> toSetResponses(List<ExerciseSet> sets) {
    return sets.stream().map(this::toResponse).toList();
  }
}
