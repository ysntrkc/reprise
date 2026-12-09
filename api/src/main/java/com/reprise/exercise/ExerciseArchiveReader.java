package com.reprise.exercise;

import java.util.List;
import java.util.UUID;

import com.reprise.exercise.dto.response.ExerciseDetailResponse;

public interface ExerciseArchiveReader {

  List<ExerciseDetailResponse> allLiveCustom(UUID userId);
}
