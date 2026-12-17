package com.reprise.importer;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.reprise.export.ExportColumn;
import com.reprise.export.ExportProfile;

/**
 * What an uploaded file's header row says about itself.
 *
 * <p>{@code foreign} is true when the header matched no profile of ours exactly. {@code profile} is
 * then {@link ExportProfile#SUMMARY}, because a foreign file carries none of our ids and there is
 * nothing for the id-matching path to work with.
 *
 * <p>{@code mappedColumns} and {@code ignoredColumns} are reported in the file's own spelling, not
 * in ours, so the preview can quote the user's header back to them. Every column of the upload
 * appears in exactly one of the two lists.
 *
 * <p>{@code dialect} says whose export a foreign file is; it is {@link Dialect#GENERIC} for every
 * file of ours and for a foreign file that matches no known dialect.
 *
 * <p>{@code columnMap} maps each usable CSV header to the key used to read its cells. Dialects keep
 * their own normalised keys until their rewrite; JSON has already read its keys and needs no map.
 */
record DetectedProfile(
    ExportProfile profile,
    boolean foreign,
    List<String> mappedColumns,
    List<String> ignoredColumns,
    Dialect dialect,
    Map<String, String> columnMap) {

  private static final Set<String> MEASURES =
      Set.of(
          ExportColumn.WEIGHT_KG.header(),
          ExportColumn.REPS.header(),
          ExportColumn.SET_DURATION_SECONDS.header(),
          ExportColumn.DISTANCE_KM.header());

  DetectedProfile {
    mappedColumns = List.copyOf(mappedColumns);
    ignoredColumns = List.copyOf(ignoredColumns);
    columnMap = Map.copyOf(columnMap);
  }

  DetectedProfile(
      ExportProfile profile,
      boolean foreign,
      List<String> mappedColumns,
      List<String> ignoredColumns) {
    this(profile, foreign, mappedColumns, ignoredColumns, Dialect.GENERIC, Map.of());
  }

  boolean genericForeign() {
    return foreign && dialect == Dialect.GENERIC;
  }

  boolean needsColumnMap() {
    var targets = columnMap.values();
    return genericForeign()
        && (!targets.contains(ExportColumn.PERFORMED_ON.header())
            || !targets.contains(ExportColumn.EXERCISE_NAME.header())
            || targets.stream().noneMatch(MEASURES::contains));
  }
}
