package com.reprise.importer;

import java.util.List;

import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.importer.dto.response.ImportProblem;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * An uploaded file, read. {@code rows} holds every record that could be read -- a record with an
 * unreadable cell is still here, with that one field null and a {@link ImportProblem} beside it.
 *
 * <p>{@code rowLines} is aligned one-to-one with {@code rows}: the source line (CSV) or flattened
 * row position (JSON) each row was read from, in the same numbering {@link ImportProblem#line()}
 * uses. It differs from a row's index once a record has been skipped or spans several lines.
 *
 * <p>{@code notices} are what the reading itself has to say about the whole file, such as the unit
 * a Strong export was assumed to be in; they belong to no session, so they carry no date.
 */
record ParsedFile(
    DetectedProfile detected,
    List<SessionExportRow> rows,
    List<ImportProblem> problems,
    List<Integer> rowLines,
    List<ImportNotice> notices) {

  ParsedFile {
    rows = List.copyOf(rows);
    problems = List.copyOf(problems);
    rowLines = List.copyOf(rowLines);
    notices = List.copyOf(notices);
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
    this(detected, rows, problems, rowLines, List.of());
  }
}
