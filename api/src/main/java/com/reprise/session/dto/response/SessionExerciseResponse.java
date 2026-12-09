package com.reprise.session.dto.response;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.reprise.session.SessionExerciseKind;

/**
 * One entry of a session's exercise list, with the sets stored beneath it.
 *
 * <p>No {@code version} and no {@code updatedAt}, for the reason {@code RoutineExerciseResponse}
 * carries neither: one {@code If-Match} on the session guards the whole aggregate, so returning a
 * version here would offer the client a value it can do nothing with.
 *
 * <p>{@code orderIndex} is the server's dense number, not the one the client sent.
 */
public record SessionExerciseResponse(
    UUID id,
    UUID exerciseId,
    String customName,
    short orderIndex,
    SessionExerciseKind kind,
    UUID supersetGroup,
    boolean bodyweight,
    Short targetSets,
    Short targetReps,
    List<String> targetSetReps,
    BigDecimal targetWeightKg,
    Integer targetDurationSeconds,
    Short targetRestSeconds,
    String note,
    List<ExerciseSetResponse> sets) {}
