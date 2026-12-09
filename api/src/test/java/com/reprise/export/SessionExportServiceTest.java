package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.export.report.SessionReportGenerator;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.export.writer.SessionJsonRenderer;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SessionExportRow;

class SessionExportServiceTest {

  private static final UUID USER_ID = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final LocalDate FROM = LocalDate.of(2026, 6, 1);
  private static final LocalDate TO = LocalDate.of(2026, 8, 10);

  @Test
  void should_encodeTheReadersRows_when_formatIsCsv() {
    // Given
    SessionReader reader = mock(SessionReader.class);
    CsvEncoder encoder = mock(CsvEncoder.class);
    SessionJsonRenderer json = mock(SessionJsonRenderer.class);
    SessionReportGenerator report = mock(SessionReportGenerator.class);
    OutputStream out = new ByteArrayOutputStream();
    List<SessionExportRow> rows = List.of(mock(SessionExportRow.class));
    given(reader.exportRows(USER_ID, FROM, TO)).willReturn(rows);
    SessionExportService service = new SessionExportService(reader, encoder, json, report);

    // When
    service.export(
        USER_ID, "lifter@example.com", ExportFormat.CSV, ExportProfile.SUMMARY, FROM, TO, out);

    // Then
    verify(encoder).write(rows, ExportProfile.SUMMARY.columns(), out);
    verifyNoInteractions(json, report);
  }

  @Test
  void should_renderTheReadersRows_when_formatIsJson() {
    // Given
    SessionReader reader = mock(SessionReader.class);
    CsvEncoder encoder = mock(CsvEncoder.class);
    SessionJsonRenderer json = mock(SessionJsonRenderer.class);
    SessionReportGenerator report = mock(SessionReportGenerator.class);
    OutputStream out = new ByteArrayOutputStream();
    List<SessionExportRow> rows = List.of(mock(SessionExportRow.class));
    given(reader.exportRows(USER_ID, FROM, TO)).willReturn(rows);
    SessionExportService service = new SessionExportService(reader, encoder, json, report);

    // When
    service.export(
        USER_ID, "lifter@example.com", ExportFormat.JSON, ExportProfile.FULL, FROM, TO, out);

    // Then
    verify(json).write(rows, ExportProfile.FULL, out);
    verifyNoInteractions(encoder, report);
  }

  @Test
  void should_takeOnlyTheReportPath_when_formatIsPdf() throws Exception {
    // Given
    SessionReader reader = mock(SessionReader.class);
    CsvEncoder encoder = mock(CsvEncoder.class);
    SessionJsonRenderer json = mock(SessionJsonRenderer.class);
    SessionReportGenerator report = mock(SessionReportGenerator.class);
    OutputStream out = mock(OutputStream.class);
    byte[] pdf = {'%', 'P', 'D', 'F', '-'};
    given(report.generate(USER_ID, "lifter@example.com", FROM, TO)).willReturn(pdf);
    SessionExportService service = new SessionExportService(reader, encoder, json, report);

    // When
    service.export(USER_ID, "lifter@example.com", ExportFormat.PDF, null, FROM, TO, out);

    // Then
    verify(out).write(pdf);
    verify(out, never()).close();
    verifyNoInteractions(reader, encoder, json);
    assertThat(pdf).startsWith('%', 'P', 'D', 'F', '-');
  }
}
