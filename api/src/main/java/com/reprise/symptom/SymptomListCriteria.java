package com.reprise.symptom;

import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import com.reprise.common.web.DateRangePageCriteria;
import com.reprise.exception.InvalidRequestException;

/** The symptom list's date range and page, plus optional region and minimum severity filters. */
record SymptomListCriteria(DateRangePageCriteria range, String bodyRegion, Short minSeverity) {

  private static final Set<String> KNOWN =
      Set.of("from", "to", "cursor", "limit", "bodyRegion", "minSeverity");

  /** The two filters as the OpenAPI document publishes them on {@code GET /symptoms}. */
  static final String BODY_REGION_DESCRIPTION =
      "Only entries for this body region; any other value is refused with 400.";

  static final String MIN_SEVERITY_DESCRIPTION =
      "Only entries with at least this severity, a whole number from 0 to 10.";

  static SymptomListCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN);
    Map<String, String[]> rangeOnly = new HashMap<>(parameterMap);
    rangeOnly.remove("bodyRegion");
    rangeOnly.remove("minSeverity");
    return new SymptomListCriteria(
        DateRangePageCriteria.from(rangeOnly),
        region(single(parameterMap, "bodyRegion")),
        severity(single(parameterMap, "minSeverity")));
  }

  private static String region(String raw) {
    if (raw != null && !BodyRegion.isKnown(raw)) {
      throw new InvalidRequestException("bodyRegion must be one of the body regions");
    }
    return raw;
  }

  private static Short severity(String raw) {
    if (raw == null) {
      return null;
    }
    int value;
    try {
      value = Integer.parseInt(raw);
    } catch (NumberFormatException exception) {
      throw new InvalidRequestException("minSeverity must be a whole number");
    }
    if (value < 0 || value > 10) {
      throw new InvalidRequestException("minSeverity must be between 0 and 10");
    }
    return (short) value;
  }
}
