package com.reprise.exercise;

import static com.reprise.common.web.QueryParameterValidation.bool;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.util.Map;
import java.util.Set;

import com.reprise.common.web.QueryParameterValidation;

/**
 * The bound query parameters for {@code GET /exercises}.
 *
 * <p>{@code limit} follows {@code CursorRequest}: zero means unspecified.
 */
record ExerciseSearchCriteria(
    String q,
    String equipment,
    String muscle,
    String category,
    String level,
    boolean ownedOnly,
    String cursor,
    int limit) {

  private static final Set<String> KNOWN_PARAMETERS =
      Set.of("q", "equipment", "muscle", "category", "level", "ownedOnly", "cursor", "limit");

  /** The filters as the OpenAPI document publishes them on {@code GET /exercises}. */
  static final String Q_DESCRIPTION =
      "Name search: matches a name that contains the text, or one that is similar to it.";

  static final String EQUIPMENT_DESCRIPTION =
      "Only exercises with exactly this equipment; the values are listed by /exercises/filters.";

  static final String MUSCLE_DESCRIPTION =
      "Only exercises with this muscle among their primary muscles; the values are listed by"
          + " /exercises/filters.";

  static final String CATEGORY_DESCRIPTION =
      "Only exercises of exactly this category; the values are listed by /exercises/filters.";

  static final String LEVEL_DESCRIPTION = "Only exercises of exactly this level.";

  static final String OWNED_ONLY_DESCRIPTION =
      "true lists only the caller's own exercises; false or absent also lists the shared"
          + " catalogue. Any other value is refused with 400.";

  /**
   * Binds the query string, refusing anything this endpoint does not understand.
   *
   * <p>An unrecognised filter is a 400 rather than a silent no-op: a client that misspells {@code
   * muscle} would otherwise receive the unfiltered catalogue and believe it was filtered. A
   * repeated parameter is refused for the same reason — taking the first would be a guess.
   *
   * <p>Takes the parameter map rather than the request so that it stays a pure function.
   */
  static ExerciseSearchCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    return new ExerciseSearchCriteria(
        single(parameterMap, "q"),
        single(parameterMap, "equipment"),
        single(parameterMap, "muscle"),
        single(parameterMap, "category"),
        single(parameterMap, "level"),
        bool("ownedOnly", single(parameterMap, "ownedOnly")),
        single(parameterMap, "cursor"),
        QueryParameterValidation.limit(single(parameterMap, "limit")));
  }

  /**
   * Builds the {@code LIKE} pattern for a normalised query.
   *
   * <p>The wildcards are escaped before the pattern is wrapped: without this, a caller sending
   * {@code q=%} matches the entire catalogue, and {@code q=_} matches every name of one character
   * or more, which is the same thing. The query declares {@code ESCAPE '!'} to agree with the
   * character used here, so a typed {@code !} has to be doubled first — escaping it last would
   * escape the escapes.
   *
   * <p>{@code !} rather than the conventional backslash, and the difference is not cosmetic: a
   * backslash would have to survive a Java text block, a Java string literal and PostgreSQL's own
   * literal rules on the way to the same place, and the ANTLR PostgreSQL grammar the IDE's Spring
   * Boot support parses {@code @Query} with reads {@code '\'} as an unterminated string and reports
   * the whole query as a syntax error. Any single character is a legal {@code LIKE} escape, so the
   * one that reads the same everywhere wins.
   */
  static String toLikePattern(String normalizedQuery) {
    String escaped = normalizedQuery.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    return "%" + escaped + "%";
  }
}
