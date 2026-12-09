package com.reprise.analytics;

import static com.reprise.common.web.QueryParameterValidation.date;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.requireOrderedRange;
import static com.reprise.common.web.QueryParameterValidation.required;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;

import com.reprise.exception.InvalidRequestException;

/** Required inclusive dates for the training summary, covering at most 366 days. */
record SummaryCriteria(LocalDate from, LocalDate to) {
  private static final Set<String> KNOWN_PARAMETERS = Set.of("from", "to");

  /** The bounds as the OpenAPI document publishes them on the summary route. */
  static final String FROM_DESCRIPTION =
      "Required. First day to include, as yyyy-MM-dd. Refused with 400 if it is after to or the"
          + " range covers more than 366 days.";

  static final String TO_DESCRIPTION = "Required. Last day to include, as yyyy-MM-dd.";

  static SummaryCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    LocalDate from = date("from", required("from", single(parameterMap, "from")));
    LocalDate to = date("to", required("to", single(parameterMap, "to")));
    requireOrderedRange(from, to);
    if (ChronoUnit.DAYS.between(from, to) + 1 > 366) {
      throw new InvalidRequestException("The range may cover at most 366 days");
    }
    return new SummaryCriteria(from, to);
  }
}
