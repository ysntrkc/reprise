package com.reprise.common.web;

import static com.reprise.common.web.QueryParameterValidation.date;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.requireOrderedRange;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

import com.reprise.common.dto.CursorRequest;

/**
 * {@code from}, {@code to}, {@code cursor} and {@code limit}, bound from the raw parameter map so
 * an unknown or repeated parameter is refused rather than ignored. Shared by the body-measurement
 * and symptom lists. A {@code limit} of 0 means "unspecified" ({@link CursorRequest}).
 */
public record DateRangePageCriteria(LocalDate from, LocalDate to, String cursor, int limit) {

  private static final Set<String> KNOWN_PARAMETERS = Set.of("from", "to", "cursor", "limit");

  /** The date bounds as the OpenAPI document publishes them wherever a route takes a range. */
  public static final String FROM_DESCRIPTION =
      "First day to include, as yyyy-MM-dd. Refused with 400 if it is after to.";

  public static final String TO_DESCRIPTION = "Last day to include, as yyyy-MM-dd.";

  public static DateRangePageCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    LocalDate from = date("from", single(parameterMap, "from"));
    LocalDate to = date("to", single(parameterMap, "to"));
    requireOrderedRange(from, to);
    return new DateRangePageCriteria(
        from,
        to,
        single(parameterMap, "cursor"),
        QueryParameterValidation.limit(single(parameterMap, "limit")));
  }
}
