package com.reprise.export.writer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.stereotype.Component;

import com.reprise.export.ColumnDefinition;

/** RFC 4180 encoder for a flat row type and its ordered column definitions. */
@Component
public class CsvEncoder {

  private static final String RECORD_SEPARATOR = "\r\n";

  public <R> void write(
      List<R> rows, List<? extends ColumnDefinition<R>> columns, OutputStream out) {
    Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
    try {
      writeRecord(writer, columns.stream().map(ColumnDefinition::header).toList());
      for (R row : rows) {
        writeRecord(writer, columns.stream().map(column -> column.read(row)).toList());
      }
      writer.flush();
    } catch (IOException e) {
      throw new UncheckedIOException("failed writing the CSV export", e);
    }
  }

  private static void writeRecord(Writer writer, List<String> values) throws IOException {
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        writer.write(',');
      }
      writer.write(escape(values.get(i)));
    }
    writer.write(RECORD_SEPARATOR);
  }

  private static String escape(String value) {
    if (value.indexOf(',') < 0
        && value.indexOf('"') < 0
        && value.indexOf('\n') < 0
        && value.indexOf('\r') < 0) {
      return value;
    }
    return '"' + value.replace("\"", "\"\"") + '"';
  }
}
