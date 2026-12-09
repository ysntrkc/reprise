package com.reprise.session.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

import com.reprise.session.SetType;

/**
 * One set of one session exercise, as stored.
 *
 * <p>No {@code version} and no {@code updatedAt}: a set has no endpoint and no {@code If-Match} of
 * its own, exactly as {@code RoutineExerciseResponse} carries neither — one {@code If-Match} on the
 * session guards the whole aggregate.
 *
 * <p>{@code setIndex} is the server's dense number, not the one the client sent.
 */
public record ExerciseSetResponse(
    UUID id,
    short setIndex,
    SetType setType,
    Short reps,
    String repsLabel,
    BigDecimal weightKg,
    boolean perSide,
    Integer durationSeconds,
    BigDecimal distanceKm,
    Short rpm,
    BigDecimal rir,
    BigDecimal rpe,
    Short restSeconds,
    boolean completed,
    String note) {}
