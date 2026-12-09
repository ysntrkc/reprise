package com.reprise.routine;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.routine.dto.response.RoutineSummaryResponse;

/**
 * Routine entities to their responses.
 *
 * <p>The children arrive as a second parameter rather than through an association: {@link Routine}
 * has no {@code @OneToMany}, deliberately — see {@link RoutineExercise} — so the caller is the only
 * layer that knows which children belong to this routine and in what order. MapStruct maps the list
 * element-wise with the method above it.
 */
@Mapper(componentModel = "spring")
public interface RoutineMapper {

  RoutineExerciseResponse toResponse(RoutineExercise exercise);

  @Mapping(target = "exercises", source = "exercises")
  RoutineDetailResponse toDetail(Routine routine, List<RoutineExercise> exercises);

  /**
   * One row of the list. {@code exerciseCount} arrives as a second parameter for the same reason
   * the children do above: it is counted over the whole page in one query, so the routine alone
   * cannot answer it.
   */
  @Mapping(target = "exerciseCount", source = "exerciseCount")
  RoutineSummaryResponse toSummary(Routine routine, int exerciseCount);
}
