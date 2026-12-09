package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.reprise.analytics.metric.DistanceMetric;
import com.reprise.analytics.metric.DurationMetric;
import com.reprise.analytics.metric.EstimatedOneRepMaxMetric;
import com.reprise.analytics.metric.TopSetWeightMetric;
import com.reprise.analytics.metric.TotalVolumeMetric;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SetEntry;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PersonalRecordContractTest {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID EXERCISE = UUID.fromString("01a00000-0000-7000-8000-000000000001");
  private static final UUID PRIOR = UUID.fromString("01a00000-0000-7000-8000-000000000002");
  private static final UUID CURRENT = UUID.fromString("01a00000-0000-7000-8000-000000000003");

  static Stream<Arguments> cases() throws IOException {
    return fixture("cases").stream().map(c -> Arguments.of(c.get("name").asString(), c));
  }

  static Stream<Arguments> estimates() throws IOException {
    return fixture("estimates").stream().map(c -> Arguments.of(c.toString(), c));
  }

  private static List<JsonNode> fixture(String key) throws IOException {
    try (InputStream in =
        PersonalRecordContractTest.class.getResourceAsStream("/contract/personal-records.json")) {
      List<JsonNode> result = new ArrayList<>();
      JSON.readTree(in).get(key).forEach(result::add);
      return result;
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  void should_matchSharedHits_when_comparingWithServerRecords(String name, JsonNode c) {
    // Given: the same eligible pool the phone compares, preserving prior-session provenance
    List<SetEntry> earlier = new ArrayList<>();
    for (JsonNode row : c.get("earlier")) {
      if (row.path("completed").asBoolean(true)) {
        earlier.add(entry(row, row.path("fromEarlierSession").asBoolean(true) ? PRIOR : CURRENT));
      }
    }
    Map<RecordType, BigDecimal> baseline =
        records(earlier.stream().filter(s -> s.sessionId().equals(PRIOR)).toList());
    Map<RecordType, BigDecimal> best = records(earlier);
    Map<RecordType, BigDecimal> candidate =
        c.get("set").path("completed").asBoolean(true)
            ? records(List.of(entry(c.get("set"), CURRENT)))
            : Map.of();

    // When: a type must have a prior-session baseline and strictly beat the whole pool
    Map<String, BigDecimal> hits = new LinkedHashMap<>();
    candidate.forEach(
        (type, value) -> {
          if (baseline.containsKey(type) && value.compareTo(best.get(type)) > 0) {
            hits.put(type.name(), value);
          }
        });

    // Then: the shared expected types and values agree with the public server API
    Map<String, BigDecimal> expected = new LinkedHashMap<>();
    for (JsonNode hit : c.get("expected")) {
      expected.put(hit.get("type").asString(), hit.get("value").decimalValue());
    }
    assertThat(hits.keySet()).containsExactlyInAnyOrderElementsOf(expected.keySet());
    hits.forEach((type, value) -> assertThat(value).isEqualByComparingTo(expected.get(type)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("estimates")
  void should_matchSharedEstimate_when_usingServerMetric(String name, JsonNode c) {
    // Given / When
    var value = new EstimatedOneRepMaxMetric().valueFor(List.of(entry(c, CURRENT)));
    // Then
    if (c.get("expected").isNull()) {
      assertThat(value).isEmpty();
    } else {
      assertThat(value).isPresent();
      assertThat(value.orElseThrow()).isEqualByComparingTo(c.get("expected").decimalValue());
    }
  }

  private static Map<RecordType, BigDecimal> records(List<SetEntry> rows) {
    SessionReader sessions = mock(SessionReader.class);
    ExerciseVisibility visibility = mock(ExerciseVisibility.class);
    when(sessions.eligibleSets(any(), any(), any(), any())).thenReturn(rows);
    when(visibility.visibleNames(any(), any())).thenReturn(Map.of(EXERCISE, "Bench"));
    var service =
        new PersonalRecordService(
            sessions,
            visibility,
            new TopSetWeightMetric(),
            new TotalVolumeMetric(),
            new EstimatedOneRepMaxMetric(),
            new DurationMetric(),
            new DistanceMetric());
    Map<RecordType, BigDecimal> result = new LinkedHashMap<>();
    service.records(CURRENT, EXERCISE).items().stream()
        .filter(r -> r.recordType() != RecordType.MAX_VOLUME)
        .forEach(r -> result.put(r.recordType(), r.value()));
    return result;
  }

  private static SetEntry entry(JsonNode row, UUID sessionId) {
    return new SetEntry(
        EXERCISE,
        sessionId,
        LocalDate.of(2026, 10, 20),
        row.path("setType").asString("WORKING"),
        row.hasNonNull("reps") ? row.get("reps").shortValue() : null,
        decimal(row, "weightKg"),
        row.path("perSide").asBoolean(false),
        row.hasNonNull("durationSeconds") ? row.get("durationSeconds").intValue() : null,
        decimal(row, "distanceKm"),
        (short) 0);
  }

  private static BigDecimal decimal(JsonNode row, String key) {
    return row.hasNonNull(key) ? row.get(key).decimalValue() : null;
  }
}
