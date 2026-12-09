package com.reprise.export;

import static com.reprise.common.web.QueryParameterValidation.date;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.requireOrderedRange;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

import com.reprise.exception.InvalidRequestException;

record MeasurementExportCriteria(ExportFormat format, LocalDate from, LocalDate to) {

  private static final Set<String> KNOWN_PARAMETERS = Set.of("format", "from", "to");

  static MeasurementExportCriteria from(Map<String, String[]> parameters) {
    requireKnown(parameters, KNOWN_PARAMETERS);
    ExportFormat format = ExportFormat.from(single(parameters, "format"));
    if (format == ExportFormat.PDF) {
      throw new InvalidRequestException("PDF is not supported for measurement exports");
    }
    LocalDate from = date("from", single(parameters, "from"));
    LocalDate to = date("to", single(parameters, "to"));
    requireOrderedRange(from, to);
    return new MeasurementExportCriteria(format, from, to);
  }
}
