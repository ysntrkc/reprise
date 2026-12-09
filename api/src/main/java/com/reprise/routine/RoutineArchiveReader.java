package com.reprise.routine;

import java.util.List;
import java.util.UUID;

import com.reprise.routine.dto.response.RoutineDetailResponse;

public interface RoutineArchiveReader {

  List<RoutineDetailResponse> allLive(UUID userId);
}
