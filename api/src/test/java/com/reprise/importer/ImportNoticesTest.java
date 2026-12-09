package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.fixture.ExportRowBuilder;
import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.session.dto.response.SessionExportRow;

class ImportNoticesTest {

  private static final LocalDate DAY = LocalDate.of(2026, 6, 1);
  private static final String ESTIMATE =
      "No completion time in the file; recorded as 2026-06-01 12:00 UTC. Sessions older than 48 hours cannot be reopened.";

  @Test
  void should_reportCompletedStatus_when_statusIsAbsent() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(DAY)
            .completedAt(Instant.parse("2026-06-01T09:00:00Z"))
            .build();
    // When / Then
    assertThat(ImportNotices.of(List.of(row)))
        .containsExactly(new ImportNotice(DAY, "Will be imported as completed."));
  }

  @Test
  void should_combineStatusAndEstimate_when_bothApplyToOneSession() {
    // Given
    SessionExportRow row = ExportRowBuilder.row().performedOn(DAY).build();
    // When / Then
    assertThat(ImportNotices.of(List.of(row)))
        .containsExactly(new ImportNotice(DAY, "Will be imported as completed. " + ESTIMATE));
  }

  @Test
  void should_reportEstimate_when_completionTimeIsMissing() {
    // Given
    SessionExportRow row = ExportRowBuilder.row().performedOn(DAY).status("COMPLETED").build();
    // When / Then
    assertThat(ImportNotices.of(List.of(row))).containsExactly(new ImportNotice(DAY, ESTIMATE));
  }

  @Test
  void should_reportInferredKindOnce_when_exerciseHasMultipleSets() {
    // Given
    SessionExportRow first =
        ExportRowBuilder.row()
            .performedOn(DAY)
            .status("COMPLETED")
            .completedAt(Instant.parse("2026-06-01T09:00:00Z"))
            .exerciseName("Treadmill")
            .orderIndex((short) 1)
            .setDurationSeconds(120)
            .build();
    SessionExportRow second =
        ExportRowBuilder.row()
            .performedOn(DAY)
            .status("COMPLETED")
            .completedAt(Instant.parse("2026-06-01T09:00:00Z"))
            .exerciseName("Treadmill")
            .orderIndex((short) 1)
            .distanceKm(new BigDecimal("1.5"))
            .build();
    // When / Then
    assertThat(ImportNotices.of(List.of(first, second)))
        .containsExactly(
            new ImportNotice(
                DAY, "\"Treadmill\" will be logged as cardio (inferred from its measures)."));
  }

  @Test
  void should_reportNoNotices_when_fullRowStatesItsDecisions() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(DAY)
            .status("COMPLETED")
            .completedAt(Instant.parse("2026-06-01T09:00:00Z"))
            .exerciseName("Treadmill")
            .kind("CARDIO")
            .distanceKm(new BigDecimal("1.5"))
            .build();
    // When / Then
    assertThat(ImportNotices.of(List.of(row))).isEmpty();
  }

  @Test
  void should_reportOnlyStatus_when_emptySessionHasCompletionTime() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(DAY)
            .completedAt(Instant.parse("2026-06-01T09:00:00Z"))
            .setDurationSeconds(120)
            .build();
    // When / Then
    assertThat(ImportNotices.of(List.of(row)))
        .containsExactly(new ImportNotice(DAY, "Will be imported as completed."));
  }

  @Test
  void should_skipNotices_when_sessionDateCouldNotBeParsed() {
    // Given: parsers retain rows with bad cells so preview can report their problems
    SessionExportRow row =
        ExportRowBuilder.row().exerciseName("Treadmill").setDurationSeconds(120).build();
    // When / Then
    assertThat(ImportNotices.of(List.of(row))).isEmpty();
  }
}
