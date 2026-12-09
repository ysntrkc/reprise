package com.reprise.exercise.dto.request;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Size;

import com.reprise.exercise.ExerciseKind;

/**
 * Creates a user-owned exercise.
 *
 * <p>The client supplies {@code id}: user-owned exercises are a synced table, and a row created
 * offline must keep its identity across the boundary. It stays optional because a client with no
 * offline life — an assistant holding an API token, or curl — has no identity to preserve; the
 * server mints one then.
 *
 * <p>{@code externalId} is {@code @Null} rather than absent from the record, so a client that sends
 * one is told it was refused instead of having it silently dropped — that column identifies a
 * catalogue row and must not be forgeable. {@code source} and {@code ownerId} are not accepted at
 * all; the server sets both.
 *
 * <p>{@code @NotBlank} is the only rule about the name here. What a name may contain beyond being
 * present is decided next to the fold that has to store it, in {@code ExerciseCatalogService}:
 * blankness alone is three different questions ({@code trim()}, {@code (?U)\s} and the format
 * characters neither removes) and answering them in two places is how they come to disagree.
 */
public record CreateExerciseRequest(
    UUID id,
    @NotBlank @Size(max = 160) String name,
    @Null String externalId,
    @Size(max = 20) String force,
    @Size(max = 20) String level,
    @Size(max = 20) String mechanic,
    @Size(max = 40) String equipment,
    @Size(max = 30) String category,
    List<@NotNull String> primaryMuscles,
    List<@NotNull String> secondaryMuscles,
    List<@NotNull String> instructions,
    ExerciseKind defaultKind)
    implements ExerciseFields {}
