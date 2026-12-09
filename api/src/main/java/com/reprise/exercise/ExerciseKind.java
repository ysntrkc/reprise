package com.reprise.exercise;

/**
 * Which measures an exercise's sets are normally logged in, used only to seed a new routine or
 * session entry's kind. Mirrors chk_exercises_default_kind. Deliberately this package's own enum
 * rather than {@code SessionExerciseKind}: {@code exercise} does not depend on {@code session}.
 */
public enum ExerciseKind {
  STRENGTH,
  CARDIO,
  HOLD
}
