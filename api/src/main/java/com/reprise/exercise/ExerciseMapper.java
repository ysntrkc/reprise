package com.reprise.exercise;

import org.mapstruct.Mapper;

import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.exercise.dto.response.ExerciseResponse;

@Mapper(componentModel = "spring")
public interface ExerciseMapper {

  ExerciseResponse toResponse(Exercise exercise);

  ExerciseDetailResponse toDetail(Exercise exercise);
}
