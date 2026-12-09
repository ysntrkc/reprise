package com.reprise.exercise;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.exercise.dto.response.ExerciseDetailResponse;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class ExerciseArchiveReaderService implements ExerciseArchiveReader {

  private final ExerciseArchiveRepository exerciseRepository;
  private final ExerciseMapper exerciseMapper;

  @Override
  @Transactional(readOnly = true)
  public List<ExerciseDetailResponse> allLiveCustom(UUID userId) {
    return exerciseRepository.findLiveCustom(userId).stream()
        .map(exerciseMapper::toDetail)
        .toList();
  }
}
