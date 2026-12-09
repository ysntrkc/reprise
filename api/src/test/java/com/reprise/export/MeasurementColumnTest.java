package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.reprise.measurement.dto.response.MeasurementExportRow;

class MeasurementColumnTest {

  @Test
  void should_defineTheTenMeasurementColumns_inWireOrder() {
    // Given/When
    String[] headers =
        java.util.Arrays.stream(MeasurementColumn.values())
            .map(MeasurementColumn::header)
            .toArray(String[]::new);

    // Then
    assertThat(headers)
        .containsExactly(
            "measured_on",
            "weight_kg",
            "body_fat_percent",
            "waist_cm",
            "chest_cm",
            "hip_cm",
            "arm_cm",
            "thigh_cm",
            "neck_cm",
            "note");
  }

  @Test
  void should_preserveDecimalScale_when_readingAMeasurement() {
    // Given
    MeasurementExportRow row =
        new MeasurementExportRow(
            LocalDate.of(2026, 9, 22),
            new BigDecimal("62.50"),
            new BigDecimal("18.5"),
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    // When/Then
    assertThat(MeasurementColumn.WEIGHT_KG.read(row)).isEqualTo("62.50");
    assertThat(MeasurementColumn.BODY_FAT_PERCENT.read(row)).isEqualTo("18.5");
  }

  @Test
  void should_renderAbsentValuesAsEmptyCells() {
    // Given
    MeasurementExportRow row =
        new MeasurementExportRow(
            LocalDate.of(2026, 9, 22), null, null, null, null, null, null, null, null, null);

    // When/Then
    assertThat(MeasurementColumn.WEIGHT_KG.read(row)).isEmpty();
    assertThat(MeasurementColumn.NOTE.read(row)).isEmpty();
  }
}
