package com.reprise.importer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.reprise.export.ExportColumn;
import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.session.SessionExerciseKind;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.response.SessionExportRow;

/** Reads the Turkish fitness spreadsheet exported as CSV. */
final class FitnessSheetDialect {
  static final String REPS_OR_TIME = "tekrar_/_süre";
  static final String SET = "set";
  static final String NOTE_SEPARATOR = " · ";
  static final Set<String> SIGNATURE = Set.of("tarih", "egzersiz", REPS_OR_TIME);
  static final Set<String> COLUMNS =
      Set.of(
          "tarih",
          "egzersiz",
          REPS_OR_TIME,
          "yer",
          "bölge_/_tür",
          SET,
          "ağırlık_(kg)",
          "mesafe_(km)",
          "rpm",
          "not");

  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("M/d/uuuu", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);

  /** A hyphen, or the en and em dash spreadsheet autocorrect turns it into. */
  private static final String DASH = "[-\u2013\u2014]";

  private static final Pattern SET_RANGE =
      Pattern.compile("(\\d{1,5})(?:\\s*" + DASH + "\\s*(\\d{1,5}))?");
  private static final Pattern QUALIFIED_REPS =
      Pattern.compile(
          "(\\d+)\\s*/\\s*(her (?:kol|taraf|bacak))",
          Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  private static final String NUMBER = "\\d{1,10}(?:\\.\\d{1,9})?";
  private static final Pattern SIDED_WEIGHT =
      Pattern.compile("(" + NUMBER + ")\\s*\\+\\s*(" + NUMBER + ")");
  private static final Pattern DURATION =
      Pattern.compile(
          "(?:(" + NUMBER + ")\\s*dk(?:\\s+(" + NUMBER + ")\\s*sn)?|(" + NUMBER + ")\\s*sn)");
  private static final Pattern DURATION_RANGE =
      Pattern.compile("(" + NUMBER + ")\\s*" + DASH + "\\s*(" + NUMBER + ")\\s*dk");
  private static final BigDecimal SECONDS_PER_MINUTE = BigDecimal.valueOf(60);

  private FitnessSheetDialect() {}

  record SetSpan(int first, int count) {}

  static SetSpan sets(String text) {
    if (text == null || text.isBlank() || text.strip().equals("-")) {
      return new SetSpan(0, 1);
    }
    Matcher match = SET_RANGE.matcher(text.strip());
    if (match.matches()) {
      int first = Integer.parseInt(match.group(1));
      int last = match.group(2) == null ? first : Integer.parseInt(match.group(2));
      int count = last - first + 1;
      if (first > 0
          && last <= Short.MAX_VALUE
          && count > 0
          && count <= ExerciseSetFields.MAX_SETS_PER_EXERCISE) {
        return new SetSpan(first, count);
      }
    }
    throw new IllegalArgumentException("Invalid Set number or range; row skipped.");
  }

  static Map<String, String> rewrite(Map<String, String> raw) {
    Map<String, String> cells = new LinkedHashMap<>();
    put(cells, ExportColumn.PERFORMED_ON, date(raw.get("tarih")));
    put(cells, ExportColumn.PLACE, raw.get("yer"));
    put(cells, ExportColumn.EXERCISE_NAME, raw.get("egzersiz"));
    if (!cells.containsKey(ExportColumn.EXERCISE_NAME.header())) {
      throw new IllegalArgumentException("Missing Egzersiz (exercise name); row skipped.");
    }
    put(cells, ExportColumn.KIND, kind(raw.get("bölge_/_tür")).name());
    put(cells, ExportColumn.EXERCISE_NOTE, raw.get("not"));
    put(cells, ExportColumn.DISTANCE_KM, raw.get("mesafe_(km)"));
    put(cells, ExportColumn.RPM, raw.get("rpm"));
    timeOrReps(cells, raw.get(REPS_OR_TIME));
    weight(cells, raw.get("ağırlık_(kg)"));
    return cells;
  }

  private static SessionExerciseKind kind(String text) {
    return text != null && text.strip().equalsIgnoreCase("Kardiyo")
        ? SessionExerciseKind.CARDIO
        : SessionExerciseKind.STRENGTH;
  }

  private static void weight(Map<String, String> cells, String text) {
    if (text == null || text.strip().equalsIgnoreCase("Vücut ağırlığı")) {
      return;
    }
    Matcher sides = SIDED_WEIGHT.matcher(text.strip());
    if (sides.matches() && equalNumbers(sides)) {
      put(cells, ExportColumn.WEIGHT_KG, sides.group(1));
      put(cells, ExportColumn.PER_SIDE, "true");
    } else {
      put(cells, ExportColumn.WEIGHT_KG, text);
    }
  }

  private static boolean equalNumbers(Matcher sides) {
    return new BigDecimal(sides.group(1)).compareTo(new BigDecimal(sides.group(2))) == 0;
  }

  private static void timeOrReps(Map<String, String> cells, String text) {
    if (text == null) {
      return;
    }
    Matcher time = DURATION.matcher(text.strip());
    Matcher range = DURATION_RANGE.matcher(text.strip());
    BigDecimal seconds = null;
    if (range.matches()
        && new BigDecimal(range.group(1)).compareTo(new BigDecimal(range.group(2))) <= 0) {
      seconds = toSeconds(range.group(1), null);
    } else if (time.matches()) {
      seconds =
          time.group(1) == null
              ? new BigDecimal(time.group(3))
              : toSeconds(time.group(1), time.group(2));
    }
    if (seconds != null) {
      put(cells, ExportColumn.SET_DURATION_SECONDS, seconds.stripTrailingZeros().toPlainString());
    } else {
      reps(cells, text.strip());
    }
  }

  private static void reps(Map<String, String> cells, String text) {
    Matcher qualified = QUALIFIED_REPS.matcher(text);
    if (qualified.matches()) {
      put(cells, ExportColumn.REPS, qualified.group(1));
      cells.merge(
          ExportColumn.EXERCISE_NOTE.header(),
          qualified.group(2),
          (note, qualifier) -> qualifier + NOTE_SEPARATOR + note);
    } else {
      put(cells, ExportColumn.REPS, text);
    }
  }

  static Optional<ImportNotice> durationNotice(String text, SessionExportRow row, int line) {
    if (row.setDurationSeconds() == null
        || text == null
        || !DURATION_RANGE.matcher(text.strip()).matches()) {
      return Optional.empty();
    }
    return Optional.of(
        new ImportNotice(
            row.performedOn(),
            "Row "
                + line
                + ": used the lower bound of \""
                + text.strip()
                + "\" ("
                + row.setDurationSeconds()
                + " seconds)."));
  }

  private static BigDecimal toSeconds(String minutes, String seconds) {
    return new BigDecimal(minutes)
        .multiply(SECONDS_PER_MINUTE)
        .add(seconds == null ? BigDecimal.ZERO : new BigDecimal(seconds));
  }

  private static String date(String text) {
    try {
      return LocalDate.parse(text == null ? "" : text.strip(), DATE).toString();
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException(
          "Missing or invalid Tarih (expected M/D/YYYY); row skipped.", e);
    }
  }

  private static void put(Map<String, String> cells, ExportColumn column, String value) {
    if (value != null) {
      String text = value.strip();
      if (!text.isEmpty() && !text.equals("-")) {
        cells.put(column.header(), text);
      }
    }
  }
}
