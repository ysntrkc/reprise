package com.reprise.importer;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.reprise.export.ExportColumn;

/** Foreign apps number sets differently; contiguous exercise blocks define their positions. */
final class ForeignExerciseBlocks {
  private final Map<String, Position> sessions = new HashMap<>();

  void number(Map<String, String> cells) {
    String session =
        cells.getOrDefault(
            ExportColumn.STARTED_AT.header(), cells.get(ExportColumn.PERFORMED_ON.header()));
    Position position = sessions.computeIfAbsent(session, ignored -> new Position());
    String name = cells.get(ExportColumn.EXERCISE_NAME.header());
    if (position.order < 0 || !Objects.equals(position.name, name)) {
      position.name = name;
      position.order++;
      position.set = 0;
    }
    cells.put(ExportColumn.ORDER_INDEX.header(), String.valueOf(position.order));
    cells.put(ExportColumn.SET_INDEX.header(), String.valueOf(++position.set));
  }

  private static final class Position {
    private String name;
    private int order = -1;
    private int set;
  }
}
