package com.reprise.routine.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.routine.dto.response.SharedRoutineEntry;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;

class RoutinePerSetSchemaTest {
  @Test
  void should_publishNullableWeightElementsAndTheAwarenessMarker() {
    ModelConverters models = ModelConverters.getInstance(true);
    for (Class<?> type : List.of(RoutineExerciseFields.class, RoutineExerciseResponse.class)) {
      Schema<?> schema = models.readAll(type).get(type.getSimpleName());
      Schema<?> weights = schema.getProperties().get("targetSetWeightsKg");
      assertThat(weights.getItems().getTypes()).contains("number", "null");
      Schema<?> reps = schema.getProperties().get("targetSetReps");
      assertThat(reps.getItems().getTypes()).contains("string");
    }
    Schema<?> request = models.readAll(ReplaceRoutineRequest.class).get("ReplaceRoutineRequest");
    assertThat(request.getProperties()).containsKey("perSetTargets");
    Schema<?> shared = models.readAll(SharedRoutineEntry.class).get("SharedRoutineEntry");
    assertThat(shared.getProperties())
        .containsKey("targetSetReps")
        .doesNotContainKey("targetSetWeightsKg");
  }
}
