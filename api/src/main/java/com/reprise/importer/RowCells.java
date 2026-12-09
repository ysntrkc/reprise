package com.reprise.importer;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.reprise.export.ExportColumn;
import com.reprise.importer.dto.response.ImportProblem;
import com.reprise.session.SessionStatus;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * One record's cells, keyed by our own column name and read as the type that column holds.
 *
 * <p>A blank cell is an absent value, never a zero and never an empty string: an empty {@code
 * weight_kg} is a weight nobody wrote down. A cell that will not parse is reported against the
 * record's line and read as null, so the record still arrives with everything else intact.
 */
record RowCells(Map<String, String> values, int line, List<ImportProblem> problems) {

  String text(ExportColumn column) {
    String value = values.get(column.header());
    return value == null || value.isEmpty() ? null : value;
  }

  /**
   * An enum column, kept as the text the row carries -- {@link SessionExportRow} holds these as
   * strings -- but checked here, and returned in our own spelling.
   *
   * <p>Checking it here rather than where the value is used is the whole point: downstream, an
   * unknown spelling is dropped and the column's own default takes over, so a session another
   * application called {@code FINISHED} would arrive completed with nothing on the preview saying
   * its status was not understood. The message lists what we do accept, because the user's next
   * move is to fix the file.
   */
  <E extends Enum<E>> String enumText(ExportColumn column, Class<E> type) {
    return parsed(
        column, value -> Enum.valueOf(type, value.toUpperCase(Locale.ROOT)).name(), names(type));
  }

  String statusText() {
    return parsed(
        ExportColumn.STATUS,
        value -> Enum.valueOf(SessionStatus.class, value.toUpperCase(Locale.ROOT)).name(),
        names(SessionStatus.class),
        "; the session will be imported as completed");
  }

  private static <E extends Enum<E>> String names(Class<E> type) {
    return "one of "
        + Arrays.stream(type.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", "));
  }

  UUID uuid(ExportColumn column) {
    return parsed(column, UUID::fromString, "a UUID");
  }

  LocalDate date(ExportColumn column) {
    return parsed(column, LocalDate::parse, "a date");
  }

  Instant instant(ExportColumn column) {
    return parsed(column, Instant::parse, "a timestamp");
  }

  Integer integer(ExportColumn column) {
    return parsed(column, Integer::valueOf, "a whole number");
  }

  Short shortValue(ExportColumn column) {
    return parsed(column, Short::valueOf, "a whole number");
  }

  BigDecimal decimal(ExportColumn column) {
    return parsed(column, BigDecimal::new, "a number");
  }

  Boolean bool(ExportColumn column) {
    return parsed(column, RowCells::toBoolean, "true or false");
  }

  /**
   * {@code Boolean.valueOf} answers false for "yes" and for "sheep"; an unreadable cell must be
   * reported, not quietly turned into a value the user never wrote.
   */
  private static Boolean toBoolean(String value) {
    if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) {
      return Boolean.valueOf(value);
    }
    throw new IllegalArgumentException(value);
  }

  private <T> T parsed(ExportColumn column, Function<String, T> parse, String expected) {
    return parsed(column, parse, expected, "");
  }

  private <T> T parsed(
      ExportColumn column, Function<String, T> parse, String expected, String suffix) {
    String value = text(column);
    if (value == null) {
      return null;
    }
    try {
      return parse.apply(value.strip());
    } catch (IllegalArgumentException | DateTimeParseException e) {
      problems.add(
          new ImportProblem(
              line, column.header() + " is not " + expected + ": \"" + value + "\"" + suffix));
      return null;
    }
  }
}
