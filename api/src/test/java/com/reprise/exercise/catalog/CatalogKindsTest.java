package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.reprise.exercise.ExerciseKind;

class CatalogKindsTest {

  @ParameterizedTest
  @CsvSource(
      nullValues = "NULL",
      value = {
        "stretching, HOLD",
        "Stretching, HOLD",
        "cardio, CARDIO",
        "CARDIO, CARDIO",
        "strength, STRENGTH",
        "plyometrics, STRENGTH",
        "powerlifting, STRENGTH",
        "'', STRENGTH",
        "NULL, STRENGTH"
      })
  void should_mapCategoryToKind_when_catalogueEntryIsImported(
      String category, ExerciseKind expected) {
    // given / when
    ExerciseKind kind = CatalogKinds.fromCategory(category);

    // then
    assertThat(kind).isEqualTo(expected);
  }
}
