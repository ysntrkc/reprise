package com.reprise.importer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import org.springframework.stereotype.Component;

import com.reprise.exception.InvalidRequestException;
import com.reprise.export.ExportColumn;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.importer.dto.response.ImportColumnPreview;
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
 * other three hundred records. A record whose field count disagrees with the header is skipped,
 * since lining up what is left could silently attribute values to the wrong columns. Fitness sheet
 * rows are also skipped if they lack a usable date, exercise name or set span.
 */
@Component
class CsvSessionParser {

  // Keep preview size bounded even when a small file repeats long cells across many sets.
  private static final long MAX_EXPANDED_CELL_CHARS = 8L * 1024 * 1024;
  private static final int SAMPLE_CHARS = 80;

  private final ProfileDetector detector;

  CsvSessionParser(ProfileDetector detector) {
    this.detector = detector;
  }

  ParsedFile parse(InputStream in) {
    return parse(in, ImportContext.DEFAULT);
  }

  ParsedFile parse(InputStream in, ImportContext context) {
    return parse(in, context, null);
  }

  ParsedFile parse(InputStream in, ImportContext context, byte[] columnMap) {
    try {
      return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), context, columnMap);
    } catch (IOException e) {
      throw new UncheckedIOException("failed reading the uploaded file", e);
    }
  }

  ParsedFile parse(String content) {
    return parse(content, ImportContext.DEFAULT);
  }

  ParsedFile parse(String content, ImportContext context) {
    return parse(content, context, null);
  }

  private ParsedFile parse(String content, ImportContext context, byte[] columnMap) {
    List<CsvReader.CsvRecord> records = CsvReader.read(content);
    if (records.isEmpty()) {
      return new ParsedFile(detector.detect(List.of(), columnMap), List.of(), List.of(), List.of());
    }
    List<String> header = records.get(0).fields();
    DetectedProfile detected = detector.detect(header, columnMap);
    List<CsvReader.CsvRecord> data = records.subList(1, records.size());
    List<ImportColumnPreview> columns =
        detected.genericForeign() ? columnPreviews(header, data, detected.columnMap()) : List.of();
    if (detected.needsColumnMap()) {
      return new ParsedFile(detected, List.of(), List.of(), List.of(), List.of(), columns);
    }
    List<SessionExportRow> rows = new ArrayList<>();
    List<Integer> rowLines = new ArrayList<>();
    List<ImportProblem> problems = new ArrayList<>();
    Sink sink = new Sink(rows, rowLines, problems);
    Walk walk = new Walk();
    for (CsvReader.CsvRecord record : data) {
      readRecord(detected, header, record, context, walk, sink);
    }
    finishFitnessSets(walk, sink);
    if (detected.dialect() == Dialect.STRONG) {
      walk.notices.addAll(ImportNotices.strong(context.unit(), walk.restTimers));
    }
    return new ParsedFile(detected, rows, problems, rowLines, walk.notices, columns);
  }

  private static List<ImportColumnPreview> columnPreviews(
      List<String> header, List<CsvReader.CsvRecord> data, Map<String, String> columnMap) {
    List<CsvReader.CsvRecord> valid =
        data.stream().filter(record -> record.fields().size() == header.size()).toList();
    List<ImportColumnPreview> columns = new ArrayList<>(header.size());
    for (int i = 0; i < header.size(); i++) {
      int index = i;
      String name = header.get(i);
      List<String> samples =
          valid.stream()
              .map(row -> row.fields().get(index))
              .filter(v -> !v.isBlank())
              .limit(3)
              .map(CsvSessionParser::sample)
              .toList();
      columns.add(new ImportColumnPreview(name, samples, columnMap.get(name)));
    }
    return columns;
  }

  /** A column picker needs a hint of the content, not an arbitrarily large cell echoed back. */
  private static String sample(String value) {
    return value.length() <= SAMPLE_CHARS ? value : value.substring(0, SAMPLE_CHARS) + "\u2026";
  }

  /** Where one record's results go. */
  private record Sink(
      List<SessionExportRow> rows, List<Integer> rowLines, List<ImportProblem> problems) {}

  /** One expanded set, held back until every row of its exercise block has given its note. */
  private record FitnessSet(
      Map<String, String> cells, int line, ForeignExerciseBlocks.Block block, String duration) {}

  /** What reading a dialect's file carries from one record to the next. */
  private static final class Walk {
    private int restTimers;
    private long fitnessCellChars;
    private final ForeignExerciseBlocks blocks = new ForeignExerciseBlocks();
    private final List<ImportNotice> notices = new ArrayList<>();
    private final List<FitnessSet> fitnessSets = new ArrayList<>();
    private final Map<ForeignExerciseBlocks.Block, StringJoiner> blockNotes = new HashMap<>();

    private void checkExpansion(Map<String, String> cells, String note, int count) {
      fitnessCellChars += count * cells.values().stream().mapToLong(String::length).sum();
      if (note != null) {
        fitnessCellChars += note.length() + FitnessSheetDialect.NOTE_SEPARATOR.length();
      }
      if (fitnessSets.size() + count > ImportConfirmRequest.MAX_ROWS
          || fitnessCellChars > MAX_EXPANDED_CELL_CHARS) {
        throw new InvalidRequestException(
            "The expanded fitness sheet is too large; split the CSV and import it in parts.");
      }
    }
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
    Map<String, String> raw = cellsOf(detected, header, record.fields());
    Dialect dialect = detected.dialect();
    if (ForeignDialect.skips(dialect, raw)) {
      walk.restTimers++;
      return;
    }
    if (dialect == Dialect.FITNESS_SHEET) {
      expandFitnessSets(raw, context, record.line(), walk, sink.problems());
      return;
    }
    Map<String, String> cells = ForeignDialect.rewrite(dialect, raw, context);
    if (dialect != Dialect.GENERIC) {
      walk.blocks.number(cells);
    }
    append(cells, record.line(), sink);
  }

  private static void expandFitnessSets(
      Map<String, String> raw,
      ImportContext context,
      int line,
      Walk walk,
      List<ImportProblem> problems) {
    Map<String, String> cells;
    FitnessSheetDialect.SetSpan sets;
    try {
      cells = ForeignDialect.rewrite(Dialect.FITNESS_SHEET, raw, context);
      sets = FitnessSheetDialect.sets(raw.get(FitnessSheetDialect.SET));
    } catch (IllegalArgumentException e) {
      problems.add(new ImportProblem(line, e.getMessage()));
      return;
    }
    String note = cells.remove(ExportColumn.EXERCISE_NOTE.header());
    walk.checkExpansion(cells, note, sets.count());
    String duration = raw.get(FitnessSheetDialect.REPS_OR_TIME);
    for (int i = 0; i < sets.count(); i++) {
      Map<String, String> set = new LinkedHashMap<>(cells);
      if (sets.first() > 0) {
        set.put(ExportColumn.SET_INDEX.header(), String.valueOf(sets.first() + i));
      }
      ForeignExerciseBlocks.Block block = walk.blocks.number(set);
      if (i == 0 && note != null) {
        walk.blockNotes
            .computeIfAbsent(block, ignored -> new StringJoiner(FitnessSheetDialect.NOTE_SEPARATOR))
            .add(note);
      }
      walk.fitnessSets.add(new FitnessSet(set, line, block, i == 0 ? duration : null));
    }
  }

  private static void finishFitnessSets(Walk walk, Sink sink) {
    Set<ForeignExerciseBlocks.Block> written = new HashSet<>();
    for (FitnessSet set : walk.fitnessSets) {
      // The builder reads an exercise's note from its first row. Do not echo long notes per set.
      StringJoiner notes = walk.blockNotes.get(set.block());
      if (notes != null && written.add(set.block())) {
        set.cells().put(ExportColumn.EXERCISE_NOTE.header(), notes.toString());
      }
      SessionExportRow row = append(set.cells(), set.line(), sink);
      FitnessSheetDialect.durationNotice(set.duration(), row, set.line())
          .ifPresent(walk.notices::add);
    }
  }

  private static SessionExportRow append(Map<String, String> cells, int line, Sink sink) {
    SessionExportRow row =
        ExportRowAssembler.assemble(new RowCells(cells, line, sink.problems()), null);
    sink.rows().add(row);
    sink.rowLines().add(line);
    return row;
  }

  /**
   * Keyed by the canonical column name for a generic or Reprise file. Known dialects keep their own
   * names until {@link ForeignDialect} rewrites them.
   *
   * <p>A column the detector did not map is not read at all. Neither aliases nor overrides give a
   * foreign file an id target, so nothing downstream has to remember not to trust its ids.
   */
  private static Map<String, String> cellsOf(
      DetectedProfile detected, List<String> header, List<String> fields) {
    Map<String, String> cells = new LinkedHashMap<>();
    for (int i = 0; i < header.size(); i++) {
      String column = detected.columnMap().get(header.get(i));
      if (column != null) {
        cells.put(column, fields.get(i));
      }
    }
    return cells;
  }
}
