package com.reprise.exercise;

import java.util.List;
import java.util.UUID;

public record SharedExercise(
    UUID id,
    boolean catalogue,
    boolean live,
    String name,
    ExerciseKind defaultKind,
    String equipment,
    List<String> primaryMuscles,
    List<String> secondaryMuscles,
    List<String> instructions) {}
