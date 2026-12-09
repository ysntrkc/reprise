package com.reprise.export.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.export.SymptomExportRow;
import com.reprise.measurement.dto.response.MeasurementExportRow;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class FlatJsonRendererTest {

  private static final Instant FROZEN_INSTANT = Instant.parse("2026-09-22T12:00:00Z");
  private final Clock clock = Clock.fixed(FROZEN_INSTANT, ZoneOffset.UTC);
  private final JsonMapper mapper = JsonMapper.builder().build();
  private final FlatJsonRenderer renderer = new FlatJsonRenderer(clock, mapper);

  @Test
  void should_renderFlatSymptomArray_insideEnvelopeWithAllKeysAndKeepStreamOpen() throws Exception {
    // Given
    UUID bIssueId = UUID.fromString("018f2c00-0000-7000-8000-000000000002");
    UUID bSessionId = UUID.fromString("018f2c00-0000-7000-8000-000000000003");
    UUID bExerciseId = UUID.fromString("018f2c00-0000-7000-8000-000000000004");

    SymptomExportRow row1 =
        new SymptomExportRow(
            LocalDate.of(2026, 9, 5),
            "KNEE_LEFT",
            (short) 4,
            "Pain after squat",
            "Left knee pain",
            "KNEE_LEFT",
            "OPEN",
            LocalDate.of(2026, 9, 1),
            null,
            LocalDate.of(2026, 9, 5),
            "Barbell Squat",
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            UUID.randomUUID());

    SymptomExportRow row2 =
        new SymptomExportRow(
            LocalDate.of(2026, 9, 15),
            "CHEST",
            (short) 2,
            null,
            "",
            "B SECRET REGION",
            "",
            null,
            null,
            null,
            "",
            bSessionId,
            bExerciseId,
            "B CUSTOM",
            bIssueId);

    TrackedOutputStream out = new TrackedOutputStream();

    // When
    renderer.writeSymptoms(List.of(row1, row2), out);

    // Then
    assertThat(out.isClosed()).isFalse();

    JsonNode root = mapper.readTree(out.toByteArray());
    assertThat(root.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(root.get("exportedAt").asString()).isEqualTo("2026-09-22T12:00:00Z");
    assertThat(root.get("from").asString()).isEqualTo("2026-09-05");
    assertThat(root.get("to").asString()).isEqualTo("2026-09-15");

    JsonNode symptoms = root.get("symptoms");
    assertThat(symptoms).hasSize(2);

    JsonNode first = symptoms.get(0);
    assertThat(first.get("occurred_on").asString()).isEqualTo("2026-09-05");
    assertThat(first.get("body_region").asString()).isEqualTo("KNEE_LEFT");
    assertThat(first.get("severity").asString()).isEqualTo("4");
    assertThat(first.get("description").asString()).isEqualTo("Pain after squat");
    assertThat(first.get("issue_title").asString()).isEqualTo("Left knee pain");
    assertThat(first.get("issue_status").asString()).isEqualTo("OPEN");
    assertThat(first.get("issue_opened_on").asString()).isEqualTo("2026-09-01");
    assertThat(first.get("issue_resolved_on").asString()).isEqualTo("");
    assertThat(first.get("session_performed_on").asString()).isEqualTo("2026-09-05");
    assertThat(first.get("exercise_name").asString()).isEqualTo("Barbell Squat");

    JsonNode second = symptoms.get(1);
    assertThat(second.get("occurred_on").asString()).isEqualTo("2026-09-15");
    assertThat(second.get("body_region").asString()).isEqualTo("CHEST");
    assertThat(second.get("severity").asString()).isEqualTo("2");
    assertThat(second.get("description").asString()).isEqualTo("");
    assertThat(second.get("issue_title").asString()).isEqualTo("");
    assertThat(second.get("issue_status").asString()).isEqualTo("");
    assertThat(second.get("issue_opened_on").asString()).isEqualTo("");
    assertThat(second.get("issue_resolved_on").asString()).isEqualTo("");
    assertThat(second.get("session_performed_on").asString()).isEqualTo("");
    assertThat(second.get("exercise_name").asString()).isEqualTo("");

    List<String> expectedKeys =
        List.of(
            "occurred_on",
            "body_region",
            "severity",
            "description",
            "issue_title",
            "issue_status",
            "issue_opened_on",
            "issue_resolved_on",
            "session_performed_on",
            "exercise_name");
    for (String key : expectedKeys) {
      assertThat(first.has(key)).isTrue();
      assertThat(second.has(key)).isTrue();
    }

    String rawJson = out.toString(StandardCharsets.UTF_8);
    assertThat(rawJson)
        .doesNotContain(bSessionId.toString())
        .doesNotContain(bExerciseId.toString())
        .doesNotContain(bIssueId.toString())
        .doesNotContain("B SECRET REGION")
        .doesNotContain("B CUSTOM");

    assertThat(first.has("issue_body_region")).isFalse();
    assertThat(first.has("related_session_id")).isFalse();
    assertThat(first.has("related_exercise_id")).isFalse();
    assertThat(first.has("issue_id")).isFalse();
    assertThat(first.has("custom_exercise_name")).isFalse();
  }

  @Test
  void should_renderEmptySymptomsArrayWithNullBounds_when_rowsEmpty() throws Exception {
    // Given
    TrackedOutputStream out = new TrackedOutputStream();

    // When
    renderer.writeSymptoms(List.of(), out);

    // Then
    assertThat(out.isClosed()).isFalse();

    JsonNode root = mapper.readTree(out.toByteArray());
    assertThat(root.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(root.get("exportedAt").asString()).isEqualTo("2026-09-22T12:00:00Z");
    assertThat(root.get("from").isNull()).isTrue();
    assertThat(root.get("to").isNull()).isTrue();
    assertThat(root.get("symptoms")).isEmpty();
  }

  @Test
  void should_writeAFlatMeasurementArray_insideTheEnvelope() {
    // Given
    MeasurementExportRow row =
        new MeasurementExportRow(
            LocalDate.of(2026, 9, 22),
            new BigDecimal("62.50"),
            new BigDecimal("18.5"),
            new BigDecimal("81.1"),
            null,
            null,
            null,
            null,
            null,
            "morning");
    TrackedOutputStream out = new TrackedOutputStream();

    // When
    renderer.writeMeasurements(List.of(row), out);
    JsonNode root = mapper.readTree(out.toByteArray());

    // Then
    assertThat(out.isClosed()).isFalse();
    assertThat(root.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(root.get("exportedAt").asString()).isEqualTo("2026-09-22T12:00:00Z");
    assertThat(root.get("from").asString()).isEqualTo("2026-09-22");
    assertThat(root.get("to").asString()).isEqualTo("2026-09-22");
    assertThat(root.get("measurements")).hasSize(1);
    assertThat(root.get("measurements").get(0).get("weight_kg").asString()).isEqualTo("62.50");
    assertThat(root.get("measurements").get(0).has("exercises")).isFalse();
  }

  private static final class TrackedOutputStream extends ByteArrayOutputStream {
    private boolean closed;

    @Override
    public void close() throws IOException {
      this.closed = true;
      super.close();
    }

    boolean isClosed() {
      return closed;
    }
  }
}
