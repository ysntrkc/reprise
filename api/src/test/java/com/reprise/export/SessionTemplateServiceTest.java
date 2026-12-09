package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.export.writer.SessionJsonRenderer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;

class SessionTemplateServiceTest {

  @Test
  void should_writeTheSummaryHeaderAndOneExampleRow_when_formatIsCsv() {
    // Given
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    SessionTemplateService service =
        new SessionTemplateService(
            new CsvEncoder(), org.mockito.Mockito.mock(SessionJsonRenderer.class));

    // When
    service.write(ExportFormat.CSV, out);

    // Then
    String csv = out.toString(StandardCharsets.UTF_8);
    assertThat(csv)
        .isEqualTo(
            "performed_on,place,exercise_name,set_index,set_type,reps,weight_kg,per_side,"
                + "rir,rpe,set_duration_seconds,distance_km,is_completed,session_note\r\n"
                + "2026-09-22,Home Gym,Bench Press,1,WORKING,8,62.50,false,2.0,,"
                + "45,5.00,true,Felt strong\r\n");
  }

  @Test
  void should_delegateJsonToTheSessionRenderer() {
    // Given
    CsvEncoder csv = org.mockito.Mockito.mock(CsvEncoder.class);
    SessionJsonRenderer json = org.mockito.Mockito.mock(SessionJsonRenderer.class);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    SessionTemplateService service = new SessionTemplateService(csv, json);

    // When
    service.write(ExportFormat.JSON, out);

    // Then
    org.mockito.Mockito.verify(json).writeTemplate(out);
    org.mockito.Mockito.verifyNoInteractions(csv);
  }

  @Test
  void should_rejectPdf_when_noSessionTemplateReportExists() {
    // Given
    SessionTemplateService service =
        new SessionTemplateService(
            org.mockito.Mockito.mock(CsvEncoder.class),
            org.mockito.Mockito.mock(SessionJsonRenderer.class));

    // When/Then
    assertThatThrownBy(() -> service.write(ExportFormat.PDF, new ByteArrayOutputStream()))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("PDF");
  }

  @Test
  void should_writeOneExampleSession_when_formatIsJson() {
    // Given
    JsonMapper mapper = JsonMapper.builder().build();
    SessionJsonRenderer renderer =
        new SessionJsonRenderer(
            java.time.Clock.fixed(
                java.time.Instant.parse("2026-09-22T12:00:00Z"), java.time.ZoneOffset.UTC),
            mapper);
    SessionTemplateService service = new SessionTemplateService(new CsvEncoder(), renderer);
    ByteArrayOutputStream out = new ByteArrayOutputStream();

    // When
    service.write(ExportFormat.JSON, out);
    JsonNode root = mapper.readTree(out.toByteArray());

    // Then
    assertThat(root.get("profile").asString()).isEqualTo("SUMMARY");
    assertThat(root.get("sessions")).hasSize(1);
    assertThat(root.get("sessions").get(0).get("exercises").get(0).get("sets")).hasSize(1);
    assertThat(
            root.get("sessions")
                .get(0)
                .get("exercises")
                .get(0)
                .get("sets")
                .get(0)
                .get("weight_kg")
                .asString())
        .isEqualTo("62.50");
    assertThat(root.get("sessions").get(0).get("exercises").get(0).get("sets").get(0).get("rpe"))
        .isEqualTo(NullNode.getInstance());
  }
}
