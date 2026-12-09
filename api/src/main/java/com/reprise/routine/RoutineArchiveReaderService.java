package com.reprise.routine;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.routine.dto.response.RoutineDetailResponse;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class RoutineArchiveReaderService implements RoutineArchiveReader {

  private final RoutineRepository routines;
  private final RoutineExerciseRepository children;
  private final RoutineMapper mapper;

  @Override
  @Transactional(readOnly = true)
  public List<RoutineDetailResponse> allLive(UUID userId) {
    return routines.findArchiveRoots(userId).stream()
        .map(
            r ->
                mapper.toDetail(
                    r, children.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(r.getId())))
        .toList();
  }
}
