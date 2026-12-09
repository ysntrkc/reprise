package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.DraftRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.session.dto.response.WorkoutSessionResponse;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The server half of the from-session contract. The PWA composes the same routine offline in {@code
 * web/src/features/routine/fromSession.ts}, and both runtimes read one fixture, {@code
 * contract/routine-from-session.json}, so neither can drift without failing its own suite (spec
 * 2026-10-17 R18). The fixture is the factory's raw output; the factory is the reference, so a
 * failure here means the fixture is wrong.
 */
class RoutineDraftFactoryContractTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID ROUTINE_ID = UUID.fromString("01a00000-0000-7000-8000-00000000ffff");

  static Stream<Arguments> cases() throws IOException {
    try (InputStream in =
        RoutineDraftFactoryContractTest.class.getResourceAsStream(
            "/contract/routine-from-session.json")) {
      List<Arguments> cases = new ArrayList<>();
      for (JsonNode each : JSON.readTree(in).get("cases")) {
        cases.add(Arguments.of(each.get("name").asString(), each));
      }
      return cases.stream();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  void should_matchTheSharedCase(String name, JsonNode contractCase) {
    // Given: the session exactly as the API sends it, and the name the caller gave, if any
    WorkoutSessionResponse session =
        JSON.treeToValue(contractCase.get("session"), WorkoutSessionResponse.class);
    JsonNode explicitName = contractCase.get("explicitName");
    String requested =
        explicitName == null || explicitName.isNull() ? null : explicitName.asString();

    // When: the factory composes the routine
    CreateRoutineRequest composed =
        RoutineDraftFactory.compose(
            session, new DraftRoutineRequest(null, requested, null), ROUTINE_ID);

    // Then: it matches the shared expectation field by field, absent meaning null
    JsonNode expected = contractCase.get("expected");
    assertThat(composed.name()).isEqualTo(expected.get("name").asString());
    assertThat(composed.placeId()).isEqualTo(uuid(expected, "placeId"));
    assertThat(composed.description()).isNull();
    JsonNode entries = expected.get("exercises");
    assertThat(composed.exercises()).hasSize(entries.size());
    for (int i = 0; i < entries.size(); i++) {
      assertEntry(composed.exercises().get(i), entries.get(i));
    }
  }

  private static void assertEntry(RoutineExerciseFields actual, JsonNode expected) {
    assertThat(actual.exerciseId()).isEqualTo(uuid(expected, "exerciseId"));
    assertThat(actual.customName()).isEqualTo(text(expected, "customName"));
    assertThat(actual.orderIndex()).isEqualTo(expected.get("orderIndex").shortValue());
    assertThat(actual.kind().name()).isEqualTo(expected.get("kind").asString());
    assertThat(actual.supersetGroup()).isEqualTo(uuid(expected, "supersetGroup"));
    assertThat(actual.bodyweight()).isEqualTo(expected.get("bodyweight").booleanValue());
    assertThat(actual.targetSets()).isEqualTo(shortOrNull(expected, "targetSets"));
    assertThat(actual.targetReps()).isEqualTo(text(expected, "targetReps"));
    if (expected.has("targetSetReps") && !expected.get("targetSetReps").isNull()) {
      List<String> list = new ArrayList<>();
      for (JsonNode elem : expected.get("targetSetReps")) {
        list.add(elem.asString());
      }
      assertThat(actual.targetSetReps()).isEqualTo(list);
    } else {
      assertThat(actual.targetSetReps()).isNull();
    }
    assertThat(actual.targetRestSeconds()).isEqualTo(shortOrNull(expected, "targetRestSeconds"));
    assertThat(actual.note()).isEqualTo(text(expected, "note"));
    assertThat(actual.targetDurationSeconds()).isNull();
    assertThat(actual.targetWeightKg()).isNull();
    assertThat(actual.targetSetWeightsKg()).isNull();
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asString();
  }

  private static UUID uuid(JsonNode node, String field) {
    String value = text(node, field);
    return value == null ? null : UUID.fromString(value);
  }

  private static Short shortOrNull(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.shortValue();
  }
}
