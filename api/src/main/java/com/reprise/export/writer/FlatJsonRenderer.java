package com.reprise.export.writer;

import java.io.OutputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import com.reprise.export.ColumnDefinition;
import com.reprise.export.MeasurementColumn;
import com.reprise.export.SymptomColumn;
import com.reprise.export.SymptomExportRow;
import com.reprise.export.dto.response.MeasurementExportEnvelope;
import com.reprise.export.dto.response.SymptomExportEnvelope;
import com.reprise.measurement.dto.response.MeasurementExportRow;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;

/**
 * Serialises a flat resource -- symptoms or measurements -- as one array of rows inside its own
 * export envelope. Every value is the column's CSV text, so the two formats cannot drift.
 */
@Component
public class FlatJsonRenderer {

  private final Clock clock;
  private final ObjectWriter objectWriter;

  public FlatJsonRenderer(Clock clock, ObjectMapper objectMapper) {
    this.clock = clock;
    this.objectWriter = ExportJson.alwaysIncludeWriter(objectMapper);
  }

  public void writeSymptoms(List<SymptomExportRow> rows, OutputStream out) {
    objectWriter.writeValue(
        out,
        new SymptomExportEnvelope(
            SymptomExportEnvelope.CURRENT_SCHEMA_VERSION,
            clock.instant(),
            bound(rows, SymptomExportRow::occurredOn, Comparator.naturalOrder()),
            bound(rows, SymptomExportRow::occurredOn, Comparator.reverseOrder()),
            project(rows, List.of(SymptomColumn.values()))));
  }

  public void writeMeasurements(List<MeasurementExportRow> rows, OutputStream out) {
    objectWriter.writeValue(
        out,
        new MeasurementExportEnvelope(
            MeasurementExportEnvelope.CURRENT_SCHEMA_VERSION,
            clock.instant(),
            bound(rows, MeasurementExportRow::measuredOn, Comparator.naturalOrder()),
            bound(rows, MeasurementExportRow::measuredOn, Comparator.reverseOrder()),
            project(rows, List.of(MeasurementColumn.values()))));
  }

  private static <R> List<Map<String, String>> project(
      List<R> rows, List<? extends ColumnDefinition<R>> columns) {
    return rows.stream()
        .map(
            row -> {
              Map<String, String> values = new LinkedHashMap<>();
              for (ColumnDefinition<R> column : columns) {
                values.put(column.header(), column.read(row));
              }
              return values;
            })
        .toList();
  }

  private static <R> LocalDate bound(
      List<R> rows, Function<R, LocalDate> dateOf, Comparator<LocalDate> comparator) {
    return rows.stream().map(dateOf).filter(Objects::nonNull).min(comparator).orElse(null);
  }
}
