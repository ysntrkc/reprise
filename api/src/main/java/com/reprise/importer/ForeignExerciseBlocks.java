package com.reprise.importer;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.reprise.export.ExportColumn;

/** Foreign apps number sets differently; contiguous exercise blocks define their positions. */
final class ForeignExerciseBlocks {
  private final Map<ImportGrouping.SessionKey, Position> sessions = new HashMap<>();

  /** One exercise's contiguous run of sets inside one session. */
  record Block(ImportGrouping.SessionKey session, int order) {}

  /** Writes the row's exercise and set positions, and names the block it landed in. */
  Block number(Map<String, String> cells) {
    ImportGrouping.SessionKey session = ImportGrouping.sessionKey(cells);
    Position position = sessions.computeIfAbsent(session, ignored -> new Position());
    String name = cells.get(ExportColumn.EXERCISE_NAME.header());
    if (position.order < 0 || !Objects.equals(position.name, name)) {
      position.name = name;
      position.order++;
      position.set = 0;
    }
    cells.put(ExportColumn.ORDER_INDEX.header(), String.valueOf(position.order));
    String explicitSet = cells.get(ExportColumn.SET_INDEX.header());
    position.set = explicitSet == null ? position.set + 1 : Integer.parseInt(explicitSet);
    cells.put(ExportColumn.SET_INDEX.header(), String.valueOf(position.set));
    return new Block(session, position.order);
  }

  private static final class Position {
    private String name;
    private int order = -1;
    private int set;
  }
}
