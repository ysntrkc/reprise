package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.fixture.ExportRowBuilder;
import com.reprise.session.SessionExerciseKind;
import com.reprise.session.SessionStatus;
import com.reprise.session.dto.response.SessionExportRow;

class ImportResolutionTest {

  @Test
  void should_complete_when_statusIsAbsent() {
    // Given
    String status = null;
    // When / Then
    assertThat(ImportResolution.status(status)).isEqualTo(SessionStatus.COMPLETED);
  }

  @Test
  void should_complete_when_statusIsBlank() {
    // Given
    String status = "  ";
    // When / Then
    assertThat(ImportResolution.status(status)).isEqualTo(SessionStatus.COMPLETED);
  }

  @Test
  void should_complete_when_statusIsUnrecognised() {
    // Given
    String status = "FINISHED";
    // When / Then
    assertThat(ImportResolution.status(status)).isEqualTo(SessionStatus.COMPLETED);
  }

  @Test
  void should_keepDraft_when_fileSaysDraft() {
    // Given
    String status = "draft";
    // When / Then
    assertThat(ImportResolution.status(status)).isEqualTo(SessionStatus.DRAFT);
  }

  @Test
  void should_useFileCompletedAt_when_present() {
    // Given
    Instant completed = Instant.parse("2026-06-01T09:00:00Z");
    SessionExportRow row =
        ExportRowBuilder.row().performedOn(LocalDate.of(2026, 6, 1)).completedAt(completed).build();
    // When / Then
    assertThat(ImportResolution.completedAt(row)).isEqualTo(completed);
    assertThat(ImportResolution.completedAtEstimated(row)).isFalse();
  }

  @Test
  void should_addDuration_when_startedAndDurationKnown() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(LocalDate.of(2026, 6, 1))
            .startedAt(Instant.parse("2026-06-01T08:00:00Z"))
            .sessionDurationSeconds(3600)
            .build();
    // When / Then
    assertThat(ImportResolution.completedAt(row)).isEqualTo(Instant.parse("2026-06-01T09:00:00Z"));
    assertThat(ImportResolution.completedAtEstimated(row)).isFalse();
  }

  @Test
  void should_completeAtTheStart_when_onlyTheStartTimeIsKnown() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(LocalDate.of(2026, 6, 1))
            .startedAt(Instant.parse("2026-06-01T18:00:00Z"))
            .build();
    // When / Then
    assertThat(ImportResolution.completedAt(row)).isEqualTo(Instant.parse("2026-06-01T18:00:00Z"));
    assertThat(ImportResolution.completedAtEstimated(row)).isTrue();
  }

  @Test
  void should_useNoonUtc_when_nothingElseKnown() {
    // Given
    SessionExportRow row = ExportRowBuilder.row().performedOn(LocalDate.of(2026, 6, 1)).build();
    // When / Then
    assertThat(ImportResolution.completedAt(row)).isEqualTo(Instant.parse("2026-06-01T12:00:00Z"));
    assertThat(ImportResolution.completedAtEstimated(row)).isTrue();
  }

  @Test
  void should_notInventCompletion_when_draft() {
    // Given
    SessionExportRow row = ExportRowBuilder.row().status("DRAFT").build();
    // When / Then
    assertThat(ImportResolution.completedAt(row)).isNull();
    assertThat(ImportResolution.completedAtEstimated(row)).isFalse();
  }

  @Test
  void should_returnNoCompletion_when_theRowHasNoDate() {
    // Given
    SessionExportRow row = ExportRowBuilder.row().build();
    // When / Then
    assertThat(ImportResolution.completedAt(row)).isNull();
    assertThat(ImportResolution.completedAtEstimated(row)).isFalse();
  }

  @Test
  void should_inferStrength_when_anyRepsOrWeight() {
    // Given
    List<SessionExportRow> rows =
        List.of(
            ExportRowBuilder.row().reps((short) 5).build(),
            ExportRowBuilder.row().distanceKm(new BigDecimal("1.5")).build());
    // When / Then
    assertThat(ImportResolution.inferredKind(rows)).contains(SessionExerciseKind.STRENGTH);
  }

  @Test
  void should_inferCardio_when_distanceOrRpmWithoutStrength() {
    // Given
    List<SessionExportRow> rows =
        List.of(ExportRowBuilder.row().distanceKm(new BigDecimal("1.5")).build());
    // When / Then
    assertThat(ImportResolution.inferredKind(rows)).contains(SessionExerciseKind.CARDIO);
  }

  @Test
  void should_inferHold_when_durationOnly() {
    // Given
    List<SessionExportRow> rows = List.of(ExportRowBuilder.row().setDurationSeconds(30).build());
    // When / Then
    assertThat(ImportResolution.inferredKind(rows)).contains(SessionExerciseKind.HOLD);
  }

  @Test
  void should_inferNothing_when_noMeasures() {
    // Given
    List<SessionExportRow> rows = List.of(ExportRowBuilder.row().build());
    // When / Then
    assertThat(ImportResolution.inferredKind(rows)).isEmpty();
  }

  @Test
  void should_preferFileKind_when_stated() {
    // Given
    List<SessionExportRow> rows =
        List.of(ExportRowBuilder.row().kind("HOLD").reps((short) 5).build());
    // When / Then
    assertThat(ImportResolution.kind(rows)).isEqualTo(SessionExerciseKind.HOLD);
    assertThat(ImportResolution.inferredKind(rows)).isEmpty();
  }

  @Test
  void should_useTheStatedKind_when_onlyALaterRowStatesIt() {
    // Given
    List<SessionExportRow> rows =
        List.of(
            ExportRowBuilder.row().reps((short) 5).build(),
            ExportRowBuilder.row().kind("CARDIO").build());

    // When / Then
    assertThat(ImportResolution.kind(rows)).isEqualTo(SessionExerciseKind.CARDIO);
    assertThat(ImportResolution.inferredKind(rows)).isEmpty();
  }
}
