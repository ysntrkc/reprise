package com.reprise.exercise.catalog;

import java.util.Locale;

import com.reprise.exercise.ExerciseKind;

/**
 * free-exercise-db's {@code category} read as a default kind. The same mapping as V21's backfill —
 * change both or neither. Anything unrecognised is {@code STRENGTH}, the kind every entry had
 * before this existed.
 */
public final class CatalogKinds {

  private CatalogKinds() {}

  public static ExerciseKind fromCategory(String category) {
    if (category == null) {
      return ExerciseKind.STRENGTH;
    }
    return switch (category.strip().toLowerCase(Locale.ROOT)) {
      case "stretching" -> ExerciseKind.HOLD;
      case "cardio" -> ExerciseKind.CARDIO;
      default -> ExerciseKind.STRENGTH;
    };
  }
}
