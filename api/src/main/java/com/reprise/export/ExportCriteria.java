package com.reprise.export;

import static com.reprise.common.web.QueryParameterValidation.date;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.requireOrderedRange;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

import com.reprise.exception.InvalidRequestException;

/**
 * Binds the raw query map so that misspelt or repeated filters cannot silently change the export.
 */
record ExportCriteria(ExportFormat format, ExportProfile profile, LocalDate from, LocalDate to) {
  private static final Set<String> KNOWN_PARAMETERS = Set.of("format", "profile", "from", "to");

  static ExportCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    ExportFormat format = ExportFormat.from(single(parameterMap, "format"));
    requireAvailableFormat(format, parameterMap.containsKey("profile"));
    // Null rather than the FULL default when the format is PDF: a profile chooses between two
    // column lists of flat rows, and a report has neither, so "not applicable" is the honest
    // value to hand down. Sending one is already a 400 above.
    ExportProfile profile =
        format == ExportFormat.PDF ? null : ExportProfile.from(single(parameterMap, "profile"));
    LocalDate from = date("from", single(parameterMap, "from"));
    LocalDate to = date("to", single(parameterMap, "to"));
    requireOrderedRange(from, to);
    return new ExportCriteria(format, profile, from, to);
  }

  /**
   * A profile chooses between two column lists of the same flat rows, and the report has neither.
   * Sending one is a misunderstanding worth a 400 rather than a parameter worth ignoring.
   */
  private static void requireAvailableFormat(ExportFormat format, boolean hasProfile) {
    if (format == ExportFormat.PDF && hasProfile) {
      throw new InvalidRequestException("profile is not supported for PDF");
    }
  }
}
