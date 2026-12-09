package com.reprise.routine.dto.response;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.reprise.routine.RoutineExerciseKind;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One entry of a routine's exercise list.
 *
 * <p>No {@code version} and no {@code updatedAt}, though the row carries both. A child has no
 * endpoint and no {@code If-Match} of its own — one {@code If-Match} on the routine guards the
 * whole list — so returning a version here would offer the client a value it can do nothing with
 * and invite it to send one back.
 *
 * <p>{@code orderIndex} is the server's dense number, not the one the client sent.
 */
public record RoutineExerciseResponse(
    UUID id,
    UUID exerciseId,
    String customName,
    short orderIndex,
    RoutineExerciseKind kind,
    UUID supersetGroup,
    boolean bodyweight,
    Short targetSets,
    String targetReps,
    Short targetRestSeconds,
    Integer targetDurationSeconds,
    BigDecimal targetWeightKg,
    List<String> targetSetReps,
    @ArraySchema(schema = @Schema(types = {"number", "null"})) List<BigDecimal> targetSetWeightsKg,
    String note) {}
