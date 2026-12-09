package com.reprise.export;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.reprise.export.report.SessionReportGenerator;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.export.writer.SessionJsonRenderer;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SessionExportRow;

import lombok.RequiredArgsConstructor;

/** Dispatches the three session-export formats without a row-type-blind writer registry. */
@Service
@RequiredArgsConstructor
class SessionExportService {

  private final SessionReader sessionReader;
  private final CsvEncoder csvEncoder;
  private final SessionJsonRenderer jsonRenderer;
  private final SessionReportGenerator reportGenerator;

  void export(
      UUID userId,
      String subject,
      ExportFormat format,
      ExportProfile profile,
      LocalDate from,
      LocalDate to,
      OutputStream out) {
    Runnable action =
        switch (format) {
          case CSV -> () -> writeCsv(userId, profile, from, to, out);
          case JSON -> () -> writeJson(userId, profile, from, to, out);
          case PDF -> () -> writeReport(userId, subject, from, to, out);
        };
    action.run();
  }

  private void writeCsv(
      UUID userId, ExportProfile profile, LocalDate from, LocalDate to, OutputStream out) {
    List<SessionExportRow> rows = sessionReader.exportRows(userId, from, to);
    csvEncoder.write(rows, profile.columns(), out);
  }

  private void writeJson(
      UUID userId, ExportProfile profile, LocalDate from, LocalDate to, OutputStream out) {
    List<SessionExportRow> rows = sessionReader.exportRows(userId, from, to);
    jsonRenderer.write(rows, profile, out);
  }

  private void writeReport(
      UUID userId, String subject, LocalDate from, LocalDate to, OutputStream out) {
    byte[] pdf = reportGenerator.generate(userId, subject, from, to);
    try {
      out.write(pdf);
    } catch (IOException e) {
      throw new UncheckedIOException("failed writing the report to the response", e);
    }
  }
}
