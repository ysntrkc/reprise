package com.reprise.analytics;

import java.util.List;

/**
 * Third copy of the catalogue's seventeen muscles, alongside {@code
 * web/src/features/balance/muscles.ts} and {@code ExerciseFiltersIT.MUSCLES}. {@code
 * CanonicalMusclesTest} pins their order so catalogue changes cannot change the not-trained list.
 */
final class CanonicalMuscles {
  static final List<String> NAMES =
      List.of(
          "abdominals",
          "abductors",
          "adductors",
          "biceps",
          "calves",
          "chest",
          "forearms",
          "glutes",
          "hamstrings",
          "lats",
          "lower back",
          "middle back",
          "neck",
          "quadriceps",
          "shoulders",
          "traps",
          "triceps");

  private CanonicalMuscles() {}
}
