package com.reprise.routine.dto.response;

import java.util.List;

public record SharedRoutinePayload(
    String routineName,
    String description,
    SharePerson sharedBy,
    List<SharedRoutineEntry> exercises) {}
