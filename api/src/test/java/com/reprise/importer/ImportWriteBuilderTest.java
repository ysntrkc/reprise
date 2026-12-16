package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.fixture.ExportRowBuilder;
import com.reprise.fixture.ExportRowFixture;
import com.reprise.session.SessionExerciseKind;
import com.reprise.session.SessionStatus;
import com.reprise.session.dto.response.SessionExportRow;

class ImportWriteBuilderTest {

  @Test
  void should_writeCompletedWithNoonEstimate_when_summaryRowsCarryNoStatus() {
    // Given
    UUID exerciseId = UUID.randomUUID();
    ExportRowBuilder base =
        ExportRowBuilder.row()
            .performedOn(LocalDate.of(2026, 6, 1))
            .exerciseName("Back Squat")
            .orderIndex((short) 0);
    SessionExportRow first =
        base.setIndex((short) 0).reps((short) 5).weightKg(new BigDecimal("100")).build();
    SessionExportRow second =
        base.setIndex((short) 1).reps((short) 5).weightKg(new BigDecimal("105")).build();

    // When
    var request =
        ImportWriteBuilder.create(
            null,
            null,
            List.of(new ResolvedRow(first, exerciseId), new ResolvedRow(second, exerciseId)));

    // Then
    assertThat(request.status()).isEqualTo(SessionStatus.COMPLETED);
    assertThat(request.completedAt()).isEqualTo(Instant.parse("2026-06-01T12:00:00Z"));
    assertThat(request.exercises()).hasSize(1);
    assertThat(request.exercises().get(0).sets()).hasSize(2);
  }

  @Test
  void should_carryThePerSetPlan_when_theExerciseIsStrength() {
    // Given: a strength row whose session froze a pyramid plan
    SessionExportRow row =
        ExportRowFixture.withTargetSetReps(ExportRowFixture.fullRow("n"), "12", "10", "8");

    // When
    var request =
        ImportWriteBuilder.create(null, null, List.of(new ResolvedRow(row, row.exerciseId())));

    // Then
    assertThat(request.exercises())
        .singleElement()
        .satisfies(e -> assertThat(e.targetSetReps()).containsExactly("12", "10", "8"));
  }

  @Test
  void should_dropThePerSetPlan_when_theExerciseIsNotStrength() {
    // Given: a hand-edited file naming a plan on a cardio entry, which the session write refuses
    SessionExportRow row =
        ExportRowFixture.withTargetSetReps(
            ExportRowBuilder.row()
                .performedOn(LocalDate.of(2026, 6, 1))
                .exerciseName("Treadmill")
                .orderIndex((short) 0)
                .kind("CARDIO")
                .setDurationSeconds(1800)
                .build(),
            "12");

    // When
    var request =
        ImportWriteBuilder.create(null, null, List.of(new ResolvedRow(row, UUID.randomUUID())));

    // Then
    assertThat(request.exercises())
        .singleElement()
        .satisfies(e -> assertThat(e.targetSetReps()).isNull());
  }

  @Test
  void should_writeCardio_when_treadmillRowHasOnlyDurationAndDistance() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(LocalDate.of(2026, 6, 1))
            .exerciseName("Treadmill")
            .orderIndex((short) 0)
            .setDurationSeconds(1800)
            .distanceKm(new BigDecimal("5.0"))
            .build();

    // When
    var request =
        ImportWriteBuilder.create(null, null, List.of(new ResolvedRow(row, UUID.randomUUID())));

    // Then
    assertThat(request.exercises())
        .singleElement()
        .extracting(e -> e.kind())
        .isEqualTo(SessionExerciseKind.CARDIO);
  }

  @Test
  void should_keepDraftAndNoCompletedAt_when_fullRowSaysDraft() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row().performedOn(LocalDate.of(2026, 6, 1)).status("DRAFT").build();

    // When
    var request = ImportWriteBuilder.create(null, null, List.of(new ResolvedRow(row, null)));

    // Then
    assertThat(request.status()).isEqualTo(SessionStatus.DRAFT);
    assertThat(request.completedAt()).isNull();
  }

  @Test
  void should_buildOneSetWithRpm_when_rowHasOnlyRpmAndNoSetIdOrIndex() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(LocalDate.of(2026, 6, 1))
            .exerciseName("Spin Bike")
            .orderIndex((short) 0)
            .rpm((short) 90)
            .build();

    // When
    var request =
        ImportWriteBuilder.create(null, null, List.of(new ResolvedRow(row, UUID.randomUUID())));

    // Then
    assertThat(request.exercises().get(0).sets()).hasSize(1);
    assertThat(request.exercises().get(0).sets().get(0).rpm()).isEqualTo((short) 90);
  }
}
