package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.exception.InvalidRequestException;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.export.writer.FlatJsonRenderer;
import com.reprise.measurement.BodyMeasurementService;
import com.reprise.measurement.dto.response.MeasurementExportRow;

class MeasurementExportServiceTest {

  private static final UUID USER_ID = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
  private static final LocalDate FROM = LocalDate.of(2026, 9, 1);
  private static final LocalDate TO = LocalDate.of(2026, 9, 30);

  @Test
  void should_encodeTheOwnedRows_when_formatIsCsv() {
    // Given
    BodyMeasurementService measurements = mock(BodyMeasurementService.class);
    CsvEncoder encoder = mock(CsvEncoder.class);
    FlatJsonRenderer json = mock(FlatJsonRenderer.class);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    List<MeasurementExportRow> rows = List.of(mock(MeasurementExportRow.class));
    given(measurements.exportRows(USER_ID, FROM, TO)).willReturn(rows);
    MeasurementExportService service = new MeasurementExportService(measurements, encoder, json);

    // When
    service.export(USER_ID, ExportFormat.CSV, FROM, TO, out);

    // Then
    verify(measurements).exportRows(USER_ID, FROM, TO);
    verify(encoder).write(rows, List.of(MeasurementColumn.values()), out);
    verifyNoInteractions(json);
  }

  @Test
  void should_renderTheOwnedRows_when_formatIsJson() {
    // Given
    BodyMeasurementService measurements = mock(BodyMeasurementService.class);
    CsvEncoder encoder = mock(CsvEncoder.class);
    FlatJsonRenderer json = mock(FlatJsonRenderer.class);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    List<MeasurementExportRow> rows = List.of(mock(MeasurementExportRow.class));
    given(measurements.exportRows(USER_ID, FROM, TO)).willReturn(rows);
    MeasurementExportService service = new MeasurementExportService(measurements, encoder, json);

    // When
    service.export(USER_ID, ExportFormat.JSON, FROM, TO, out);

    // Then
    verify(measurements).exportRows(USER_ID, FROM, TO);
    verify(json).writeMeasurements(rows, out);
    verifyNoInteractions(encoder);
  }

  @Test
  void should_rejectPdf_beforeReadingMeasurements() {
    // Given
    BodyMeasurementService measurements = mock(BodyMeasurementService.class);
    MeasurementExportService service =
        new MeasurementExportService(
            measurements, mock(CsvEncoder.class), mock(FlatJsonRenderer.class));

    // When/Then
    assertThatThrownBy(
            () -> service.export(USER_ID, ExportFormat.PDF, FROM, TO, new ByteArrayOutputStream()))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("PDF");
    verifyNoInteractions(measurements);
  }
}
