package com.reprise.importer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.importer.dto.response.ImportProblem;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * Reads an uploaded CSV back into export rows.
 *
 * <p>The escaping is {@link CsvReader}'s, which mirrors {@code CsvEncoder}'s, so the writer and the
 * parser cannot disagree about a quoted comma or a doubled quote.
 *
 * <p>A cell that will not parse is reported against its record's line and leaves that one field
 * null; the record still arrives. One bad cell in a year of history must not cost the user the
 * other three hundred records. A record whose field COUNT disagrees with the header is the one
 * exception and is skipped: that is almost always broken quoting, and lining up what is left would
 * attribute values to the wrong columns silently, which is worse than losing one row visibly.
 */
@Component
class CsvSessionParser {

  private final ProfileDetector detector;

  CsvSessionParser(ProfileDetector detector) {
    this.detector = detector;
  }

  ParsedFile parse(InputStream in) {
    return parse(in, ImportContext.DEFAULT);
  }

  ParsedFile parse(InputStream in, ImportContext context) {
    try {
      return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), context);
    } catch (IOException e) {
      throw new UncheckedIOException("failed reading the uploaded file", e);
    }
  }

  ParsedFile parse(String content) {
    return parse(content, ImportContext.DEFAULT);
  }

  ParsedFile parse(String content, ImportContext context) {
    List<CsvReader.CsvRecord> records = CsvReader.read(content);
    if (records.isEmpty()) {
      return new ParsedFile(detector.detect(List.of()), List.of(), List.of(), List.of());
    }
    List<String> header = records.get(0).fields();
    DetectedProfile detected = detector.detect(header);
    List<SessionExportRow> rows = new ArrayList<>();
    List<Integer> rowLines = new ArrayList<>();
    List<ImportProblem> problems = new ArrayList<>();
    Walk walk = new Walk();
    for (CsvReader.CsvRecord record : records.subList(1, records.size())) {
      readRecord(detected, header, record, context, walk, new Sink(rows, rowLines, problems));
    }
    List<ImportNotice> notices =
        detected.dialect() == Dialect.STRONG
            ? ImportNotices.strong(context.unit(), walk.restTimers)
            : List.of();
    return new ParsedFile(detected, rows, problems, rowLines, notices);
  }

  /** Where one record's results go. */
  private record Sink(
      List<SessionExportRow> rows, List<Integer> rowLines, List<ImportProblem> problems) {}

  /** What reading a dialect's file carries from one record to the next. */
  private static final class Walk {
    private int restTimers;
    private final ForeignExerciseBlocks blocks = new ForeignExerciseBlocks();
  }

  private void readRecord(
      DetectedProfile detected,
      List<String> header,
      CsvReader.CsvRecord record,
      ImportContext context,
      Walk walk,
      Sink sink) {
    if (record.fields().size() != header.size()) {
      sink.problems()
          .add(
              new ImportProblem(
                  record.line(),
                  "expected " + header.size() + " fields, found " + record.fields().size()));
      return;
    }
    Map<String, String> cells = cellsOf(detected, header, record.fields(), context, walk);
    if (cells == null) {
      return;
    }
    sink.rows()
        .add(
            ExportRowAssembler.assemble(new RowCells(cells, record.line(), sink.problems()), null));
    sink.rowLines().add(record.line());
  }

  /**
   * Keyed by our own column name, so a foreign header is translated once, here. A Strong or Hevy
   * record is read by its own names and then rewritten by {@link ForeignDialect}, which is the one
   * place their units, dates and zeros are understood. Null means the record is not a set at all.
   *
   * <p>A column the detection did not map is not read at all. That is the one place a foreign
   * file's ids are refused: the detector reports them ignored, and a header this list does not
   * carry never reaches a cell, so nothing downstream has to remember not to trust it.
   */
  private Map<String, String> cellsOf(
      DetectedProfile detected,
      List<String> header,
      List<String> fields,
      ImportContext context,
      Walk walk) {
    Dialect dialect = detected.dialect();
    Set<String> usable = Set.copyOf(detected.mappedColumns());
    Map<String, String> cells = new LinkedHashMap<>();
    for (int i = 0; i < header.size(); i++) {
      String column = usable.contains(header.get(i)) ? columnOf(dialect, header.get(i)) : null;
      if (column != null) {
        cells.put(column, fields.get(i));
      }
    }
    if (dialect == Dialect.GENERIC) {
      return cells;
    }
    if (ForeignDialect.skips(dialect, cells)) {
      walk.restTimers++;
      return null;
    }
    Map<String, String> rewritten = ForeignDialect.rewrite(dialect, cells, context);
    walk.blocks.number(rewritten);
    return rewritten;
  }

  /** A dialect keeps the file's own name; the rewrite, not the alias table, translates it. */
  private String columnOf(Dialect dialect, String header) {
    return dialect == Dialect.GENERIC
        ? detector.columnFor(header)
        : ProfileDetector.normalise(header);
  }
}
