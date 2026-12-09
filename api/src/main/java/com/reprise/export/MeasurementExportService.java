package com.reprise.export;

import java.io.OutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.reprise.exception.InvalidRequestException;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.export.writer.FlatJsonRenderer;
import com.reprise.measurement.BodyMeasurementService;
import com.reprise.measurement.dto.response.MeasurementExportRow;

import lombok.RequiredArgsConstructor;

/** Reads and renders one caller's measurements. */
@Service
@RequiredArgsConstructor
class MeasurementExportService {

  private final BodyMeasurementService measurements;
  private final CsvEncoder csvEncoder;
  private final FlatJsonRenderer jsonRenderer;

  void export(UUID userId, ExportFormat format, LocalDate from, LocalDate to, OutputStream out) {
    Runnable action =
        switch (format) {
          case CSV -> () -> writeCsv(userId, from, to, out);
          case JSON -> () -> writeJson(userId, from, to, out);
          case PDF ->
              () -> {
                throw new InvalidRequestException("PDF is not supported for measurement exports");
              };
        };
    action.run();
  }

  private void writeCsv(UUID userId, LocalDate from, LocalDate to, OutputStream out) {
    List<MeasurementExportRow> rows = measurements.exportRows(userId, from, to);
    csvEncoder.write(rows, List.of(MeasurementColumn.values()), out);
  }

  private void writeJson(UUID userId, LocalDate from, LocalDate to, OutputStream out) {
    List<MeasurementExportRow> rows = measurements.exportRows(userId, from, to);
    jsonRenderer.writeMeasurements(rows, out);
  }
}
