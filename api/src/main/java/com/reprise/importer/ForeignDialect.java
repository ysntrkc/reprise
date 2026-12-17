package com.reprise.importer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.reprise.export.ExportColumn;

/**
 * Rewrites records of known dialects into our own cells, before {@link RowCells} reads them. Their
 * column names, date spellings, units, and absent-value conventions are translated here or in the
 * spreadsheet dialect, so the rest of the import only ever sees the columns, kilograms and instants
 * it already understands.
 *
 * <p>The raw cells are keyed by the file's own header, normalised as {@link ProfileDetector}
 * normalises it. A value that cannot be read is passed through as it was written, so {@link
 * RowCells} reports it against its line instead of the file losing it silently.
 */
final class ForeignDialect {

  private static final BigDecimal KG_PER_POUND = new BigDecimal("0.45359237");
  private static final BigDecimal KM_PER_MILE = new BigDecimal("1.609344");

  private static final Pattern DURATION =
      Pattern.compile("(?:(\\d{1,6})\\s*h)?\\s*(?:(\\d{1,6})\\s*m)?\\s*(?:(\\d{1,6})\\s*s)?");

  private static final List<DateTimeFormatter> WALL_CLOCK =
      List.of(
          DateTimeFormatter.ofPattern("d MMM uuuu, HH:mm", Locale.ENGLISH),
          DateTimeFormatter.ofPattern("MMM d, uuuu, HH:mm", Locale.ENGLISH));

  /** Strong's {@code Workout Name} is left out: a session has no title of its own. */
  private static final Set<String> STRONG_COLUMNS =
      Set.of(
          "date",
          "duration",
          "exercise_name",
          "set_order",
          "weight",
          "reps",
          "distance",
          "seconds",
          "notes",
          "workout_notes",
          "rpe");

  /**
   * Hevy's {@code title} and {@code superset_id} are left out: a session has no title, and our
   * superset groups are UUIDs that a number from another app must not stand in for.
   */
  private static final Set<String> HEVY_COLUMNS =
      Set.of(
          "start_time",
          "end_time",
          "description",
          "exercise_title",
          "exercise_notes",
          "set_index",
          "set_type",
          "weight_kg",
          "weight_lbs",
          "reps",
          "distance_km",
          "distance_miles",
          "duration_seconds",
          "rpe");

  private ForeignDialect() {}

  /** The normalised headers this dialect reads; every other column of its file is ignored. */
  static Set<String> known(Dialect dialect) {
    return switch (dialect) {
      case STRONG -> STRONG_COLUMNS;
      case HEVY -> HEVY_COLUMNS;
      case FITNESS_SHEET -> FitnessSheetDialect.COLUMNS;
      case GENERIC -> Set.of();
    };
  }

  /** Strong logs the rest timer as a row of its own, which carries no set. */
  static boolean skips(Dialect dialect, Map<String, String> raw) {
    String order = raw.get("set_order");
    return dialect == Dialect.STRONG
        && order != null
        && ProfileDetector.normalise(order).equals("rest_timer");
  }

  static Map<String, String> rewrite(Dialect dialect, Map<String, String> raw, ImportContext ctx) {
    return switch (dialect) {
      case STRONG -> strong(raw, ctx);
      case HEVY -> hevy(raw, ctx.zone());
      case FITNESS_SHEET -> FitnessSheetDialect.rewrite(raw);
      case GENERIC -> raw;
    };
  }

  private static Map<String, String> strong(Map<String, String> raw, ImportContext ctx) {
    Map<String, String> cells = new LinkedHashMap<>();
    moment(cells, raw.get("date"), ctx.zone(), true);
    put(cells, ExportColumn.SESSION_DURATION_SECONDS, duration(raw.get("duration")));
    put(cells, ExportColumn.EXERCISE_NAME, raw.get("exercise_name"));
    put(cells, ExportColumn.SET_TYPE, strongSetType(raw.get("set_order")));
    // Strong states no unit, so its distances follow the weights: pounds go with miles.
    boolean imperial = ctx.unit() == WeightUnit.LB;
    measures(cells, raw, "weight", imperial, "distance", imperial, "seconds");
    put(cells, ExportColumn.EXERCISE_NOTE, raw.get("notes"));
    put(cells, ExportColumn.SESSION_NOTE, raw.get("workout_notes"));
    return cells;
  }

  /** The header names Hevy's unit, so it overrides whatever the uploader's account uses. */
  private static Map<String, String> hevy(Map<String, String> raw, ZoneId zone) {
    Map<String, String> cells = new LinkedHashMap<>();
    moment(cells, raw.get("start_time"), zone, true);
    moment(cells, raw.get("end_time"), zone, false);
    put(cells, ExportColumn.SESSION_NOTE, raw.get("description"));
    put(cells, ExportColumn.EXERCISE_NAME, raw.get("exercise_title"));
    put(cells, ExportColumn.EXERCISE_NOTE, raw.get("exercise_notes"));
    put(cells, ExportColumn.SET_TYPE, hevySetType(raw.get("set_type")));
    boolean pounds = raw.containsKey("weight_lbs");
    boolean miles = raw.containsKey("distance_miles");
    measures(
        cells,
        raw,
        pounds ? "weight_lbs" : "weight_kg",
        pounds,
        miles ? "distance_miles" : "distance_km",
        miles,
        "duration_seconds");
    return cells;
  }

  private static void measures(
      Map<String, String> cells,
      Map<String, String> raw,
      String weightKey,
      boolean pounds,
      String distanceKey,
      boolean miles,
      String secondsKey) {
    put(
        cells,
        ExportColumn.WEIGHT_KG,
        convert(absentWhenZero(raw.get(weightKey)), pounds ? KG_PER_POUND : BigDecimal.ONE, 2));
    put(cells, ExportColumn.REPS, absentWhenZero(raw.get("reps")));
    put(
        cells,
        ExportColumn.DISTANCE_KM,
        convert(absentWhenZero(raw.get(distanceKey)), miles ? KM_PER_MILE : BigDecimal.ONE, 3));
    put(cells, ExportColumn.SET_DURATION_SECONDS, absentWhenZero(raw.get(secondsKey)));
    put(cells, ExportColumn.RPE, absentWhenZero(raw.get("rpe")));
  }

  private static void put(Map<String, String> cells, ExportColumn column, String value) {
    if (value != null && !value.isBlank()) {
      cells.put(column.header(), value);
    }
  }

  /**
   * A session's start gives its day as well, read in the zone the times were written in: 23:30 in
   * Los Angeles is already tomorrow in UTC, but it was today's workout. A value that never parses
   * is kept as written, which for the start also covers a plain date.
   */
  private static void moment(
      Map<String, String> cells, String text, ZoneId zone, boolean sessionStart) {
    if (text == null || text.isBlank()) {
      return;
    }
    Optional<Instant> at = instant(text.strip(), zone);
    if (at.isEmpty()) {
      cells.put(
          (sessionStart ? ExportColumn.PERFORMED_ON : ExportColumn.COMPLETED_AT).header(), text);
    } else if (sessionStart) {
      cells.put(ExportColumn.PERFORMED_ON.header(), at.get().atZone(zone).toLocalDate().toString());
      cells.put(ExportColumn.STARTED_AT.header(), at.get().toString());
    } else {
      cells.put(ExportColumn.COMPLETED_AT.header(), at.get().toString());
    }
  }

  private static Optional<Instant> instant(String text, ZoneId zone) {
    List<Supplier<Instant>> attempts = new ArrayList<>();
    for (DateTimeFormatter format : WALL_CLOCK) {
      attempts.add(() -> LocalDateTime.parse(text, format).atZone(zone).toInstant());
    }
    attempts.add(() -> LocalDateTime.parse(text.replace(' ', 'T')).atZone(zone).toInstant());
    attempts.add(() -> Instant.parse(text));
    return attempts.stream().map(ForeignDialect::attempt).flatMap(Optional::stream).findFirst();
  }

  private static Optional<Instant> attempt(Supplier<Instant> parse) {
    try {
      return Optional.of(parse.get());
    } catch (DateTimeException e) {
      return Optional.empty();
    }
  }

  /** {@code 1h 9m} is 4140 seconds; a zero duration is as good as none. */
  private static String duration(String text) {
    if (absentWhenZero(text) == null) {
      return null;
    }
    Matcher match = DURATION.matcher(text.strip());
    if (!match.matches()) {
      return text;
    }
    long seconds = part(match, 1) * 3600 + part(match, 2) * 60 + part(match, 3);
    return seconds == 0 ? null : String.valueOf(seconds);
  }

  private static long part(Matcher match, int group) {
    return match.group(group) == null ? 0 : Long.parseLong(match.group(group));
  }

  private static String strongSetType(String order) {
    if (order == null || order.isBlank()) {
      return null;
    }
    String text = order.strip();
    return switch (text.toUpperCase(Locale.ROOT)) {
      case "W" -> "WARMUP";
      case "D" -> "DROP";
      case "F" -> "FAILURE";
      default -> text.chars().allMatch(Character::isDigit) ? "WORKING" : text;
    };
  }

  private static String hevySetType(String type) {
    if (type == null || type.isBlank()) {
      return null;
    }
    return switch (type.strip().toLowerCase(Locale.ROOT)) {
      case "normal" -> "WORKING";
      case "warmup" -> "WARMUP";
      case "dropset" -> "DROP";
      case "failure" -> "FAILURE";
      default -> type;
    };
  }

  /** Both apps write 0 for a measure the set does not have, so a cardio row has no weight. */
  private static String absentWhenZero(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return new BigDecimal(value.strip()).signum() == 0 ? null : value;
    } catch (NumberFormatException e) {
      return value;
    }
  }

  /**
   * Multiplies by the factor (one when the value is already in kilograms or kilometres) and rounds
   * to the scale the session write accepts, so a file with more decimals is rounded, not refused.
   * An absurd value (more than 12 integer digits or more than 32 decimals) is left raw so row
   * validation reports it instead of the server doing the arithmetic.
   */
  private static String convert(String value, BigDecimal factor, int scale) {
    if (value == null) {
      return value;
    }
    try {
      BigDecimal parsed = new BigDecimal(value.strip());
      if (isAbsurd(parsed)) {
        return value;
      }
      return parsed.multiply(factor).setScale(scale, RoundingMode.HALF_UP).toPlainString();
    } catch (NumberFormatException e) {
      return value;
    }
  }

  private static boolean isAbsurd(BigDecimal number) {
    return (long) number.precision() - number.scale() > 12 || number.scale() > 32;
  }
}
