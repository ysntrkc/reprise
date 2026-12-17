package com.reprise.importer;

import java.util.List;

import com.reprise.importer.dto.response.ImportColumnPreview;
import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.importer.dto.response.ImportProblem;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * An uploaded file, read. {@code rows} holds every record that could be read -- a record with an
 * unreadable cell is still here, with that one field null and a {@link ImportProblem} beside it.
 *
 * <p>{@code rowLines} is aligned one-to-one with {@code rows}: the source line (CSV) or flattened
 * row position (JSON) each row was read from, in the same numbering {@link ImportProblem#line()}
 * uses. A spreadsheet range can produce several sets that all carry the same source line.
 *
 * <p>{@code notices} explain parser decisions, such as the unit assumed for a Strong export or the
 * bound used for a duration range. File-wide notices carry no date.
 */
record ParsedFile(
    DetectedProfile detected,
    List<SessionExportRow> rows,
    List<ImportProblem> problems,
    List<Integer> rowLines,
    List<ImportNotice> notices,
    List<ImportColumnPreview> columns) {

  ParsedFile {
    rows = List.copyOf(rows);
    problems = List.copyOf(problems);
    rowLines = List.copyOf(rowLines);
    notices = List.copyOf(notices);
    columns = List.copyOf(columns);
    if (rowLines.size() != rows.size()) {
      throw new IllegalArgumentException(
          "rowLines must align one-to-one with rows: " + rowLines.size() + " vs " + rows.size());
    }
  }

  ParsedFile(
      DetectedProfile detected,
      List<SessionExportRow> rows,
      List<ImportProblem> problems,
      List<Integer> rowLines) {
    this(detected, rows, problems, rowLines, List.of(), List.of());
  }
}
