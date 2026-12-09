package com.reprise.exercise.dto.response;

import java.util.List;
import java.util.UUID;

import com.reprise.exercise.ExerciseKind;
import com.reprise.exercise.ExerciseSource;

/**
 * One row of a search result.
 *
 * <p>No image names: a search row stays small, and images are shown on the detail screen only.
 * {@link ExerciseDetailResponse#imagePaths()} carries them (sub-project 23).
 */
public record ExerciseResponse(
    UUID id,
    String name,
    String equipment,
    String category,
    ExerciseKind defaultKind,
    String level,
    List<String> primaryMuscles,
    List<String> secondaryMuscles,
    ExerciseSource source) {}
