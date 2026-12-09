package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.routine.dto.request.RoutineExerciseFields;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class RoutineEntryChecksTest {
  private static final UUID USER = UuidV7.generate();
  private static final JsonMapper JSON =
      JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
  @Mock private RoutineExerciseResolver resolver;

  @BeforeEach
  void seedEntries() {
    when(resolver.withSeededBodyweight(eq(USER), anyList()))
        .thenAnswer(call -> call.getArgument(1));
  }

  private void seedKindThrough() {
    when(resolver.withSeededKind(eq(USER), anyList())).thenAnswer(call -> call.getArgument(1));
  }

  static Stream<String> invalidEntries() {
    return Stream.of(
        "{\"targetSets\":2,\"targetSetReps\":[\"8\"]}",
        "{\"targetSetReps\":[\"8\"]}",
        "{\"targetSets\":0,\"targetSetReps\":[]}",
        "{\"targetSets\":101,\"targetSetReps\":[\"8\"]}",
        "{\"targetSets\":1,\"targetReps\":\"8\",\"targetSetReps\":[\"8\"]}",
        "{\"targetSets\":1,\"targetSetReps\":[null]}",
        "{\"targetSets\":1,\"targetSetReps\":[\"  \"]}",
        "{\"targetSets\":1,\"targetSetReps\":[\"123456789012345678901\"]}",
        "{\"kind\":\"CARDIO\",\"targetSets\":1,\"targetSetReps\":[\"8\"]}",
        "{\"kind\":\"HOLD\",\"targetSets\":1,\"targetSetReps\":[\"8\"]}",
        "{\"targetSets\":2,\"targetSetWeightsKg\":[60]}",
        "{\"targetSetWeightsKg\":[60]}",
        "{\"targetSets\":0,\"targetSetWeightsKg\":[]}",
        "{\"targetSets\":1,\"targetWeightKg\":60,\"targetSetWeightsKg\":[60]}",
        "{\"targetSets\":1,\"targetSetWeightsKg\":[-0.01]}",
        "{\"targetSets\":1,\"targetSetWeightsKg\":[10000]}",
        "{\"targetSets\":1,\"targetSetWeightsKg\":[0.001]}",
        "{\"kind\":\"CARDIO\",\"targetSets\":1,\"targetSetWeightsKg\":[60]}",
        "{\"kind\":\"HOLD\",\"targetSets\":1,\"targetSetWeightsKg\":[60]}");
  }

  @ParameterizedTest
  @MethodSource("invalidEntries")
  void should_refuseEachPerSetInvariantBeforeDenseOrdering(String source) {
    seedKindThrough();
    ObjectNode json = (ObjectNode) JSON.readTree(source);
    json.put("customName", "Press");
    RoutineExerciseFields entry = JSON.treeToValue(json, RoutineExerciseFields.class);
    assertThatThrownBy(() -> RoutineEntryChecks.denseChecked(resolver, USER, List.of(entry)))
        .isInstanceOf(FieldViolationException.class)
        .hasMessageContaining("exercises[0]");
  }

  @Test
  void should_applyTheCatalogueKindBeforeCheckingPerSetTargets() {
    RoutineExerciseFields entry =
        JSON.readValue(
            """
        {"customName":"Timed exercise","targetSets":1,"targetSetReps":["8"]}
        """,
            RoutineExerciseFields.class);
    when(resolver.withSeededKind(eq(USER), anyList()))
        .thenReturn(List.of(entry.withKind(RoutineExerciseKind.HOLD)));
    assertThatThrownBy(() -> RoutineEntryChecks.denseChecked(resolver, USER, List.of(entry)))
        .isInstanceOf(FieldViolationException.class)
        .hasMessageContaining("targetSetReps");
  }

  @Test
  void should_acceptNullAndZeroLegacyCountsWithoutArrays() {
    seedKindThrough();
    List<RoutineExerciseFields> entries =
        List.of(
            JSON.readValue("{\"customName\":\"Null count\"}", RoutineExerciseFields.class),
            JSON.readValue(
                "{\"customName\":\"Zero count\",\"targetSets\":0}", RoutineExerciseFields.class));
    when(resolver.inDenseOrder(anyList())).thenAnswer(call -> call.getArgument(0));
    assertThat(RoutineEntryChecks.denseChecked(resolver, USER, entries)).isEqualTo(entries);
  }

  @Test
  void should_acceptBothArrayBoundsAndNullWeightElements() {
    seedKindThrough();
    RoutineExerciseFields one =
        JSON.readValue(
            """
        {"customName":"Press","targetSets":1,"targetSetReps":["12345678901234567890"],
         "targetSetWeightsKg":[0]}
        """,
            RoutineExerciseFields.class);
    ObjectNode max = (ObjectNode) JSON.valueToTree(one);
    max.put("targetSets", 100);
    var reps = max.putArray("targetSetReps");
    var weights = max.putArray("targetSetWeightsKg");
    for (int i = 0; i < 100; i++) {
      reps.add("8");
      if (i % 2 == 0) weights.addNull();
      else weights.add(new BigDecimal("9999.99"));
    }
    List<RoutineExerciseFields> entries =
        List.of(one, JSON.treeToValue(max, RoutineExerciseFields.class));
    when(resolver.inDenseOrder(anyList())).thenAnswer(call -> call.getArgument(0));
    assertThat(RoutineEntryChecks.denseChecked(resolver, USER, entries)).isEqualTo(entries);
  }
}
