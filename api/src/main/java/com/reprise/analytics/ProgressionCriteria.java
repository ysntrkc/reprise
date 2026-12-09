package com.reprise.analytics;

import static com.reprise.common.web.QueryParameterValidation.date;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.requireOrderedRange;
import static com.reprise.common.web.QueryParameterValidation.required;
import static com.reprise.common.web.QueryParameterValidation.single;
import static com.reprise.common.web.QueryParameterValidation.uuid;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.reprise.exception.InvalidRequestException;

/**
 * The query parameters for {@code GET /analytics/progression}, bound exactly as {@link
 * com.reprise.session.LastValuesCriteria} binds {@code exerciseIds}: from the raw parameter map,
 * rejecting any name outside {@link #KNOWN_PARAMETERS} and any parameter sent more than once. A
 * {@code @RequestParam} cannot see a parameter it was not declared for, so an unrecognised filter
 * would otherwise be dropped silently and the caller shown unfiltered data as though it had been
 * filtered.
 *
 * <p>{@code exerciseId} and {@code metric} are required; {@code from} and {@code to} are optional
 * and, when both are present, {@code from} must not be after {@code to}. {@code metric} is parsed
 * here rather than left to Spring's enum converter so that an unknown value is this endpoint's own
 * 400 ({@link InvalidRequestException}), not a 500 from a converter failure.
 */
record ProgressionCriteria(UUID exerciseId, MetricType metric, LocalDate from, LocalDate to) {

  private static final Set<String> KNOWN_PARAMETERS = Set.of("exerciseId", "metric", "from", "to");

  /** The required parameters as the OpenAPI document publishes them on the progression route. */
  static final String EXERCISE_ID_DESCRIPTION =
      "Required. The exercise to chart; a malformed id is refused with 400.";

  static final String METRIC_DESCRIPTION =
      "Required. The series to compute; any other value is refused with 400.";

  static ProgressionCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    UUID exerciseId =
        uuid("exerciseId", required("exerciseId", single(parameterMap, "exerciseId")));
    MetricType metric = parseMetric(required("metric", single(parameterMap, "metric")));
    LocalDate from = date("from", single(parameterMap, "from"));
    LocalDate to = date("to", single(parameterMap, "to"));
    requireOrderedRange(from, to);
    return new ProgressionCriteria(exerciseId, metric, from, to);
  }

  private static MetricType parseMetric(String raw) {
    try {
      return MetricType.valueOf(raw);
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("Unknown metric: " + raw);
    }
  }
}
