package com.reprise.measurement;

import static com.reprise.common.web.QueryParameterValidation.date;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.requireOrderedRange;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

record MeasurementSeriesCriteria(MeasurementField field, LocalDate from, LocalDate to) {

  private static final Set<String> KNOWN_PARAMETERS = Set.of("field", "from", "to");

  /** The parameter as the OpenAPI document publishes it on the series route. */
  static final String FIELD_DESCRIPTION =
      "The measurement to chart; absent or any other value is refused with 400.";

  static MeasurementSeriesCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    MeasurementField field = MeasurementField.from(single(parameterMap, "field"));
    LocalDate from = date("from", single(parameterMap, "from"));
    LocalDate to = date("to", single(parameterMap, "to"));
    requireOrderedRange(from, to);
    return new MeasurementSeriesCriteria(field, from, to);
  }
}
