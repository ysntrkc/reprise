package com.reprise.importer;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

import com.reprise.export.ExportColumn;

/** Foreign apps number sets differently; contiguous exercise blocks define their positions. */
final class ForeignExerciseBlocks {
  private final Map<ImportGrouping.SessionKey, Position> sessions = new HashMap<>();

  void number(Map<String, String> cells) {
    assign(cells);
  }

  StringJoiner numberFitnessSet(Map<String, String> cells, String note) {
    Position position = assign(cells);
    if (position.notes == null) {
      position.notes = new StringJoiner(FitnessSheetDialect.NOTE_SEPARATOR);
    }
    if (note != null) {
      position.notes.add(note);
    }
    return position.notes;
  }

  private Position assign(Map<String, String> cells) {
    Position position =
        sessions.computeIfAbsent(ImportGrouping.sessionKey(cells), ignored -> new Position());
    String name = cells.get(ExportColumn.EXERCISE_NAME.header());
    if (position.order < 0 || !Objects.equals(position.name, name)) {
      position.name = name;
      position.order++;
      position.set = 0;
      position.notes = null;
    }
    cells.put(ExportColumn.ORDER_INDEX.header(), String.valueOf(position.order));
    String explicitSet = cells.get(ExportColumn.SET_INDEX.header());
    position.set = explicitSet == null ? position.set + 1 : Integer.parseInt(explicitSet);
    cells.put(ExportColumn.SET_INDEX.header(), String.valueOf(position.set));
    return position;
  }

  private static final class Position {
    private String name;
    private int order = -1;
    private int set;
    private StringJoiner notes;
  }
}
