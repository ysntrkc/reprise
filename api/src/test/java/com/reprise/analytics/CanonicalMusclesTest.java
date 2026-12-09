package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CanonicalMusclesTest {
  @Test
  void should_holdTheSeventeenNamesInPwaOrder_when_compared() {
    // Given / When / Then: web/src/features/balance/muscles.ts
    assertThat(CanonicalMuscles.NAMES)
        .containsExactly(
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
  }
}
