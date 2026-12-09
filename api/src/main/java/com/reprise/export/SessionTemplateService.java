package com.reprise.export;

import java.io.OutputStream;
import java.util.List;

import org.springframework.stereotype.Service;

import com.reprise.exception.InvalidRequestException;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.export.writer.SessionJsonRenderer;

import lombok.RequiredArgsConstructor;

/** Generates import templates from the live SUMMARY column definitions. */
@Service
@RequiredArgsConstructor
class SessionTemplateService {

  private final CsvEncoder csvEncoder;
  private final SessionJsonRenderer jsonRenderer;

  void write(ExportFormat format, OutputStream out) {
    Runnable action =
        switch (format) {
          case CSV -> () -> writeCsv(out);
          case JSON -> () -> jsonRenderer.writeTemplate(out);
          case PDF ->
              () -> {
                throw new InvalidRequestException("PDF is not supported for session templates");
              };
        };
    action.run();
  }

  private void writeCsv(OutputStream out) {
    List<ExampleColumn> columns =
        ExportProfile.SUMMARY.columns().stream().map(ExampleColumn::new).toList();
    csvEncoder.write(List.of(new ExampleRow()), columns, out);
  }

  private record ExampleRow() {}

  private record ExampleColumn(ExportColumn column) implements ColumnDefinition<ExampleRow> {

    @Override
    public String header() {
      return column.header();
    }

    @Override
    public String read(ExampleRow row) {
      String example = column.example();
      return example == null ? "" : example;
    }
  }
}
