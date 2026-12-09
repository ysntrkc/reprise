package com.reprise.routine.dto.response;

import java.util.List;
import java.util.UUID;

import com.reprise.routine.RoutineExerciseKind;

public record SharedRoutineEntry(
    String name,
    RoutineExerciseKind kind,
    boolean bodyweight,
    UUID supersetGroup,
    Short targetSets,
    String targetReps,
    List<String> targetSetReps,
    Integer targetDurationSeconds,
    Short targetRestSeconds,
    String note,
    boolean custom) {}
