package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.reprise.common.util.UuidV7;
import com.reprise.routine.dto.request.RoutineExerciseFields;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class RoutinePerSetCopiesTest {
  private static final JsonMapper JSON =
      JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
  private static final String ENTRY =
      """
      {"customName":"Press","kind":"STRENGTH","orderIndex":0,"targetSets":3,
       "targetSetReps":["12","10","8"],"targetSetWeightsKg":[60,null,80]}
      """;
  private final RoutineMapper mapper = Mappers.getMapper(RoutineMapper.class);

  @Test
  void should_preserveBothArraysThroughEverySeedCopy() {
    RoutineExerciseFields entry =
        JSON.readValue(
            """
        {"customName":"Press","targetSets":3,"targetSetReps":["12","10","8"],
         "targetSetWeightsKg":[60,null,80]}
        """,
            RoutineExerciseFields.class);
    RoutineExerciseFields copied =
        entry.withBodyweight(true).withKind(RoutineExerciseKind.STRENGTH).withOrderIndex((short) 2);
    JsonNode json = JSON.valueToTree(copied);
    assertThat(json.path("targetSetReps")).isEqualTo(JSON.readTree("[\"12\",\"10\",\"8\"]"));
    assertThat(json.path("targetSetWeightsKg").size()).isEqualTo(3);
    assertThat(json.path("targetSetWeightsKg").get(1).isNull()).isTrue();
  }

  @Test
  void should_keepBothArraysWhenCreatingAndDuplicatingChildren() {
    RoutineExerciseFields request = JSON.readValue(ENTRY, RoutineExerciseFields.class);
    RoutineExercise created =
        RoutineExerciseReconciler.children(UuidV7.generate(), List.of(request)).getFirst();
    assertArrays(created);
    RoutineExercise copy =
        RoutineExerciseReconciler.copyChildren(UuidV7.generate(), List.of(created)).getFirst();
    assertArrays(copy);
  }

  @Test
  void should_applyAndExplicitlyClearArraysOnTheSameChild() {
    UUID routine = UuidV7.generate();
    RoutineExercise existing = JSON.readValue(ENTRY, RoutineExercise.class);
    existing.setId(UuidV7.generate());
    existing.setRoutineId(routine);
    RoutineExerciseRepository repository = mock(RoutineExerciseRepository.class);
    when(repository.findByRoutineId(routine)).thenReturn(List.of(existing));
    RoutineExerciseReconciler reconciler =
        new RoutineExerciseReconciler(
            repository, Clock.fixed(Instant.parse("2026-10-17T12:00:00Z"), ZoneOffset.UTC));
    ObjectNode json = (ObjectNode) JSON.readTree(ENTRY);
    json.put("id", existing.getId().toString());
    reconciler.reconcile(routine, List.of(JSON.treeToValue(json, RoutineExerciseFields.class)));
    assertArrays(existing);
    json.remove("targetSetReps");
    json.remove("targetSetWeightsKg");
    reconciler.reconcile(routine, List.of(JSON.treeToValue(json, RoutineExerciseFields.class)));
    JsonNode cleared = JSON.valueToTree(mapper.toResponse(existing));
    assertThat(cleared.path("targetSetReps").isNull()).isTrue();
    assertThat(cleared.path("targetSetWeightsKg").isNull()).isTrue();
  }

  private void assertArrays(RoutineExercise entry) {
    JsonNode actual = JSON.valueToTree(mapper.toResponse(entry));
    assertThat(actual.path("targetSetReps")).isEqualTo(JSON.readTree("[\"12\",\"10\",\"8\"]"));
    assertThat(actual.path("targetSetWeightsKg").size()).isEqualTo(3);
    assertThat(actual.path("targetSetWeightsKg").get(0).decimalValue()).isEqualByComparingTo("60");
    assertThat(actual.path("targetSetWeightsKg").get(1).isNull()).isTrue();
    assertThat(actual.path("targetSetWeightsKg").get(2).decimalValue()).isEqualByComparingTo("80");
  }
}
