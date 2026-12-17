package com.reprise.importer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.reprise.export.ExportColumn;
import com.reprise.export.ExportProfile;

/**
 * Decides what an uploaded file is from its header row alone.
 *
 * <p>The package is {@code importer} rather than {@code import} because {@code import} is a Java
 * keyword and cannot name a package.
 *
 * <p>An exact set match against one of our own profiles means the file is ours and its ids can be
 * trusted. Order is not part of that match: the reader maps by header name, never by position, so
 * our own file re-saved with its columns shuffled is still our file. Anything else is foreign and
 * takes the name-matching path -- and a foreign file's ids are ignored even when it spells them,
 * which is what makes "the name-matching path" true rather than merely intended ({@link
 * #ID_COLUMNS}).
 *
 * <p><strong>Nothing is guessed.</strong> A header one column short of {@code FULL} is foreign, not
 * {@code FULL} with a gap -- writing rows with a silently missing field is the loss the round trip
 * exists to catch. In a foreign file, an unknown column is ignored unless the caller maps it.
 *
 * <p>Because our own profiles are recognised by exact header-set equality, adding a column to
 * {@code FULL} or {@code SUMMARY} must first add the previous header set as an accepted alias,
 * otherwise every backup written before the change will be detected as a foreign file (spec §3.9).
 */
@Component
class ProfileDetector {

  /**
   * Foreign names we accept, normalised, each pointing at the column it means. Every canonical
   * header maps to itself; the rest are the spellings other logging apps use.
   *
   * <p>Two names are deliberately absent. {@code duration} names none of the three duration columns
   * -- the session's, the exercise's target and the set's are three different quantities, and
   * picking one would produce a confidently wrong number. {@code time} is worse for the same
   * reason. A single foreign {@code notes} column IS accepted, and attached to the session: the
   * three note columns all hold free text about the same row, so a misplaced note is visible text
   * in the wrong field rather than a silently wrong measurement, and the user confirms the preview
   * before anything is written.
   */
  private static final Map<String, String> ALIASES = buildAliases();

  private static final Set<String> STRONG_SIGNATURE =
      Set.of("workout_name", "exercise_name", "set_order");

  private static final Set<String> HEVY_SIGNATURE =
      Set.of("exercise_title", "set_type", "start_time");

  DetectedProfile detect(List<String> header) {
    return detect(header, null);
  }

  DetectedProfile detect(List<String> header, byte[] columnMap) {
    Set<String> normalised =
        header.stream().map(ProfileDetector::normalise).collect(Collectors.toSet());
    for (ExportProfile profile : ExportProfile.values()) {
      if (normalised.equals(headersOf(profile))) {
        Map<String, String> targets = new HashMap<>();
        header.forEach(column -> targets.put(column, normalise(column)));
        return new DetectedProfile(profile, false, header, List.of(), Dialect.GENERIC, targets);
      }
    }
    Dialect dialect = dialectOf(normalised);
    Map<String, String> targets =
        dialect == Dialect.GENERIC && columnMap != null
            ? CsvColumnMap.read(columnMap, header)
            : automaticTargets(header, dialect);
    return foreign(header, dialect, targets);
  }

  /**
   * Whose export a foreign file is, by three headers that app writes together. This runs only after
   * our own profiles have failed to match exactly, and a file that merely shares one or two of
   * these names with an app stays generic.
   */
  private static Dialect dialectOf(Set<String> normalised) {
    if (normalised.containsAll(STRONG_SIGNATURE)) {
      return Dialect.STRONG;
    }
    if (normalised.containsAll(HEVY_SIGNATURE)) {
      return Dialect.HEVY;
    }
    return normalised.containsAll(FitnessSheetDialect.SIGNATURE)
        ? Dialect.FITNESS_SHEET
        : Dialect.GENERIC;
  }

  /**
   * Our own id columns, which a foreign file does not get to use.
   *
   * <p>Design 2.4 gives id-driven upsert to {@code FULL} alone; every other shape is name matching
   * and every row a new record. Without this, a FULL file with one column added -- foreign by the
   * exact-set rule, yet still spelling every id -- would replace live sessions by id through a path
   * the preview had just called foreign. They are reported ignored rather than dropped in silence,
   * so the user sees that the ids in their file were not used.
   */
  private static final Set<String> ID_COLUMNS =
      Set.of("session_id", "session_exercise_id", "set_id", "exercise_id", "routine_id");

  private static Map<String, String> automaticTargets(List<String> header, Dialect dialect) {
    Map<String, String> targets = new HashMap<>();
    for (String column : header) {
      String target = automaticTarget(normalise(column), dialect);
      // The first header wins; a later alias of the same column is reported ignored, because an
      // explicit map naming one target twice is refused and the picker must not offer one.
      if (target != null && !targets.containsValue(target)) {
        targets.put(column, target);
      }
    }
    return targets;
  }

  private static String automaticTarget(String normalised, Dialect dialect) {
    if (dialect == Dialect.GENERIC) {
      return ID_COLUMNS.contains(normalised) ? null : ALIASES.get(normalised);
    }
    return ForeignDialect.known(dialect).contains(normalised) ? normalised : null;
  }

  private static DetectedProfile foreign(
      List<String> header, Dialect dialect, Map<String, String> targets) {
    List<String> mapped = new ArrayList<>();
    List<String> ignored = new ArrayList<>();
    for (String column : header) {
      (targets.containsKey(column) ? mapped : ignored).add(column);
    }
    return new DetectedProfile(ExportProfile.SUMMARY, true, mapped, ignored, dialect, targets);
  }

  private static Set<String> headersOf(ExportProfile profile) {
    return profile.columns().stream().map(ExportColumn::header).collect(Collectors.toSet());
  }

  /** Case and the difference between a space and an underscore are not signal. */
  static String normalise(String header) {
    return header.strip().toLowerCase(Locale.ROOT).replace(' ', '_');
  }

  private static Map<String, String> buildAliases() {
    Map<String, String> aliases = new HashMap<>();
    for (ExportColumn column : ExportColumn.values()) {
      aliases.put(column.header(), column.header());
    }
    alias(aliases, ExportColumn.PERFORMED_ON, "date", "workout_date", "session_date");
    alias(aliases, ExportColumn.EXERCISE_NAME, "exercise", "movement");
    alias(aliases, ExportColumn.WEIGHT_KG, "weight", "load", "kg");
    alias(aliases, ExportColumn.REPS, "repetitions");
    alias(aliases, ExportColumn.SESSION_NOTE, "notes", "note", "comment", "comments");
    alias(aliases, ExportColumn.SET_INDEX, "set", "set_number", "set_no");
    alias(aliases, ExportColumn.DISTANCE_KM, "distance", "km");
    alias(aliases, ExportColumn.REST_SECONDS, "rest");
    alias(aliases, ExportColumn.PLACE, "location", "gym");
    return Map.copyOf(aliases);
  }

  private static void alias(Map<String, String> aliases, ExportColumn column, String... names) {
    for (String name : names) {
      aliases.put(name, column.header());
    }
  }
}
